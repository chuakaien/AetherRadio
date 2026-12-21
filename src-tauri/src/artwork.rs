use serde::Deserialize;
use std::collections::VecDeque;
use std::sync::Mutex;

const MAX_CACHE_ENTRIES: usize = 64;

/// Bounded, RAM-only artwork URL cache (zero disk writes, cleared on exit).
#[derive(Default)]
pub struct ArtworkCache {
    entries: Mutex<VecDeque<(String, Option<String>)>>,
}

impl ArtworkCache {
    pub fn get(&self, key: &str) -> Option<Option<String>> {
        let guard = self.entries.lock().unwrap();
        guard.iter().find(|(k, _)| k == key).map(|(_, v)| v.clone())
    }

    pub fn insert(&self, key: String, value: Option<String>) {
        let mut guard = self.entries.lock().unwrap();
        if let Some(pos) = guard.iter().position(|(k, _)| k == &key) {
            guard.remove(pos);
        }
        if guard.len() >= MAX_CACHE_ENTRIES {
            guard.pop_front();
        }
        guard.push_back((key, value));
    }
}

#[derive(Deserialize)]
struct ItunesResponse {
    #[serde(default)]
    results: Vec<ItunesItem>,
}

#[derive(Deserialize)]
struct ItunesItem {
    #[serde(rename = "artistName", default)]
    artist_name: String,
    #[serde(rename = "trackName", default)]
    track_name: String,
    #[serde(rename = "artworkUrl100")]
    artwork_url_100: Option<String>,
}

#[derive(Deserialize)]
struct DeezerResponse {
    #[serde(default)]
    data: Vec<DeezerItem>,
}

#[derive(Deserialize)]
struct DeezerItem {
    #[serde(default)]
    title: String,
    artist: Option<DeezerArtist>,
    album: Option<DeezerAlbum>,
}

#[derive(Deserialize)]
struct DeezerArtist {
    #[serde(default)]
    name: String,
}

#[derive(Deserialize)]
struct DeezerAlbum {
    cover_big: Option<String>,
    cover_medium: Option<String>,
}

/// Normalize a cleaned `Now Playing` string into a music search query.
/// Returns `None` if it does not look like a real track (e.g. single word, URL, promo).
pub fn normalize_track_query(now_playing: &str) -> Option<String> {
    let trimmed = now_playing.trim();
    if trimmed.len() < 4 || trimmed.contains("http://") || trimmed.contains("https://") {
        return None;
    }

    // Most radio stations format tracks as "Artist - Song".
    // Require a dash separator or at least 2 words to avoid random hits on station jingles.
    let has_sep = trimmed.contains(" - ") || trimmed.contains(" – ") || trimmed.contains(" — ");
    let word_count = trimmed.split_whitespace().count();
    if !has_sep && word_count < 2 {
        return None;
    }

    // Strip bracketed tags like [Official Audio] or (Radio Edit) that hurt search precision.
    let mut cleaned = String::with_capacity(trimmed.len());
    let mut in_bracket = false;
    for ch in trimmed.chars() {
        match ch {
            '[' => in_bracket = true,
            ']' => in_bracket = false,
            _ if !in_bracket => cleaned.push(ch),
            _ => {}
        }
    }

    for tag in [
        "(Radio Edit)",
        "(radio edit)",
        "(Clean)",
        "(clean)",
        "(Explicit)",
        "(explicit)",
        "(Original Mix)",
        "(Remastered)",
    ] {
        cleaned = cleaned.replace(tag, "");
    }

    let normalized = cleaned
        .replace(" – ", " ")
        .replace(" — ", " ")
        .replace(" - ", " ")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ");

    if normalized.len() < 4 {
        None
    } else {
        Some(normalized)
    }
}

fn upgrade_itunes_artwork(url: &str) -> String {
    url.replace("100x100bb", "600x600bb")
        .replace("100x100-75", "600x600-75")
}

fn token_set(s: &str) -> Vec<String> {
    s.to_lowercase()
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| w.chars().count() >= 2)
        .map(|w| w.to_string())
        .collect()
}

/// Ensure the returned catalog result plausibly matches the radio track metadata
/// so unrelated news/traffic headlines don't display random album covers.
pub fn is_plausible_match(query: &str, candidate_artist: &str, candidate_title: &str) -> bool {
    let q_tokens = token_set(query);
    if q_tokens.is_empty() {
        return false;
    }
    let combined = format!("{candidate_artist} {candidate_title}").to_lowercase();
    let hits = q_tokens
        .iter()
        .filter(|tok| combined.contains(tok.as_str()))
        .count();
    if q_tokens.len() <= 2 {
        hits >= 1
    } else {
        hits >= 2
    }
}

pub async fn fetch_artwork_url(now_playing: &str, cache: &ArtworkCache) -> Option<String> {
    let query = normalize_track_query(now_playing)?;
    let cache_key = query.to_lowercase();

    if let Some(cached) = cache.get(&cache_key) {
        return cached;
    }

    let client = reqwest::Client::builder()
        .user_agent(concat!("AetherRadio/", env!("CARGO_PKG_VERSION")))
        .timeout(std::time::Duration::from_secs(6))
        .build()
        .ok()?;

    // 1. Primary: iTunes Search API (keyless, fast CDN, broad global + C-Pop/J-Pop/K-Pop coverage)
    let mut found: Option<String> = None;
    if let Ok(resp) = client
        .get("https://itunes.apple.com/search")
        .query(&[
            ("term", query.as_str()),
            ("media", "music"),
            ("entity", "song"),
            ("limit", "3"),
        ])
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(parsed) = resp.json::<ItunesResponse>().await {
                for item in parsed.results {
                    if let Some(url) = item.artwork_url_100 {
                        if is_plausible_match(&query, &item.artist_name, &item.track_name) {
                            found = Some(upgrade_itunes_artwork(&url));
                            break;
                        }
                    }
                }
            }
        }
    }

    // 2. Fallback: Deezer public search API (keyless)
    if found.is_none() {
        if let Ok(resp) = client
            .get("https://api.deezer.com/search")
            .query(&[("q", query.as_str()), ("limit", "3")])
            .send()
            .await
        {
            if resp.status().is_success() {
                if let Ok(parsed) = resp.json::<DeezerResponse>().await {
                    for item in parsed.data {
                        let artist_name = item.artist.map(|a| a.name).unwrap_or_default();
                        let cover = item
                            .album
                            .and_then(|al| al.cover_big.or(al.cover_medium));
                        if let Some(url) = cover {
                            if is_plausible_match(&query, &artist_name, &item.title) {
                                found = Some(url);
                                break;
                            }
                        }
                    }
                }
            }
        }
    }

    cache.insert(cache_key, found.clone());
    found
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_and_filters_track_queries() {
        assert_eq!(
            normalize_track_query("Ariana Grande - hate that i made you love me (Radio Edit)"),
            Some("Ariana Grande hate that i made you love me".to_string())
        );
        assert_eq!(
            normalize_track_query("Jay Chou - 晴天 [Official]"),
            Some("Jay Chou 晴天".to_string())
        );
        assert_eq!(normalize_track_query("YES933"), None);
        assert_eq!(normalize_track_query("https://example.com"), None);
    }

    #[test]
    fn validates_plausible_matches_and_upgrades_resolution() {
        assert!(is_plausible_match(
            "Ariana Grande hate that i made you love me",
            "Ariana Grande",
            "hate that i made you love me"
        ));
        assert!(!is_plausible_match(
            "Traffic Update Highway One",
            "Taylor Swift",
            "Cruel Summer"
        ));
        assert_eq!(
            upgrade_itunes_artwork("https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg"),
            "https://is1-ssl.mzstatic.com/image/thumb/600x600bb.jpg"
        );
    }
}
