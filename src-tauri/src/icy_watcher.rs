use futures_util::StreamExt;
use reqwest::header::HeaderMap;
use std::sync::Arc;
use tauri::async_runtime::JoinHandle;
use tokio::sync::Mutex;

#[derive(Default)]
pub struct WatcherControl {
    handle: Option<JoinHandle<()>>,
    session_id: u64,
}

impl WatcherControl {
    pub fn cancel(&mut self) -> u64 {
        self.session_id += 1;
        if let Some(h) = self.handle.take() {
            h.abort();
        }
        self.session_id
    }

    pub fn set_handle(&mut self, handle: JoinHandle<()>) {
        self.handle = Some(handle);
    }

    pub fn session_id(&self) -> u64 {
        self.session_id
    }
}

fn extract_quoted_attr<'a>(s: &'a str, key: &str) -> Option<&'a str> {
    let needle = format!("{key}=\"");
    let start = s.find(&needle)? + needle.len();
    let rest = &s[start..];
    let end = rest.find('"')?;
    Some(rest[..end].trim())
}

pub fn clean_now_playing(raw: &str) -> Option<String> {
    let s = raw.trim();
    if s.is_empty() {
        return None;
    }

    // Handle iHeartRadio / Revma attribute-packed metadata:
    // e.g. `Sabrina Carpenter - text="Espresso" song_spot="M" MediaBaseId="123" ...`
    //      `DFW's Hit Music - text="106.1 Kiss FM" song_spot="T" MediaBaseId="0" ...`
    if s.contains("text=\"") || s.contains("song_spot=\"") {
        if let Some(spot) = extract_quoted_attr(s, "song_spot") {
            if !spot.eq_ignore_ascii_case("M") {
                return None;
            }
        }
        let title = extract_quoted_attr(s, "text").unwrap_or("").trim();
        let artist_raw = s
            .find("text=\"")
            .or_else(|| s.find("song_spot=\""))
            .map(|i| s[..i].trim())
            .unwrap_or("");
        let artist = artist_raw
            .trim_end_matches(|c: char| c.is_whitespace() || matches!(c, '-' | '–' | '—' | ':' | '|'))
            .trim();

        let combined = match (artist.is_empty(), title.is_empty()) {
            (false, false) if !artist.eq_ignore_ascii_case(title) => format!("{artist} - {title}"),
            (_, false) => title.to_string(),
            (false, true) => artist.to_string(),
            (true, true) => return None,
        };
        return finalize_track_title(&combined);
    }

    // Strip any stray trailing metadata attributes from other broadcasters
    let cut = [
        "MediaBaseId=",
        "itunesTrackId=",
        "amgTrackId=",
        "amgArtistId=",
        "adw_ad=",
        "durationMilliseconds=",
    ]
    .iter()
    .filter_map(|marker| s.find(marker))
    .min();

    let cleaned = match cut {
        Some(idx) => s[..idx]
            .trim()
            .trim_end_matches(|c: char| c.is_whitespace() || matches!(c, '-' | ';' | '|')),
        None => s,
    };

    finalize_track_title(cleaned)
}

fn finalize_track_title(title: &str) -> Option<String> {
    let t = title.trim();
    if t.is_empty()
        || t == "-"
        || t.eq_ignore_ascii_case("unknown")
        || t.eq_ignore_ascii_case("null")
        || t.eq_ignore_ascii_case("ad")
        || t.eq_ignore_ascii_case("commercial")
        || t.eq_ignore_ascii_case("advertisement")
    {
        None
    } else {
        Some(t.to_string())
    }
}

pub fn parse_stream_title(raw_meta: &str) -> Option<String> {
    if raw_meta.contains("adw_ad='true'") {
        return None;
    }
    let marker = "StreamTitle='";
    let start = raw_meta.find(marker)? + marker.len();
    let rest = &raw_meta[start..];
    let end = rest
        .find("';")
        .or_else(|| rest.rfind('\''))
        .unwrap_or(rest.len());
    clean_now_playing(&rest[..end])
}

fn parse_metaint(headers: &HeaderMap) -> Option<usize> {
    headers
        .get("icy-metaint")
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<usize>().ok())
        .filter(|&n| n > 0 && n < 2_000_000)
}

pub async fn run_icy_watcher<F>(
    url: String,
    session_id: u64,
    ctrl: Arc<Mutex<WatcherControl>>,
    on_track: F,
) where
    F: Fn(u64, Option<String>) + Send + Sync + 'static,
{
    // Hosts like Gensokyo Radio rate-limit parallel connections from the same IP with HTTP 401;
    // avoid opening a second metadata-only socket alongside the audio stream proxy.
    let lower_url = url.to_ascii_lowercase();
    if lower_url.contains("gensokyoradio.net") {
        return;
    }

    let Ok(client) = reqwest::Client::builder()
        .user_agent(concat!("AetherRadio/", env!("CARGO_PKG_VERSION")))
        .connect_timeout(std::time::Duration::from_secs(8))
        .build()
    else {
        return;
    };

    let Ok(mut resp) = client
        .get(&url)
        .header("Icy-MetaData", "1")
        .send()
        .await
    else {
        return;
    };

    if resp.status() == reqwest::StatusCode::FORBIDDEN {
        let Ok(retry) = client
            .get(&url)
            .header("Icy-MetaData", "1")
            .header(
                reqwest::header::USER_AGENT,
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            )
            .send()
            .await
        else {
            return;
        };
        resp = retry;
    }

    let Some(metaint) = parse_metaint(resp.headers()) else {
        // HLS or non-ICY stream; fallback polling in libVLC handles metadata if present.
        return;
    };

    let mut stream = resp.bytes_stream();
    let mut buf: Vec<u8> = Vec::with_capacity(metaint + 4096);
    let mut need_audio = metaint;
    let mut reading_len = false;
    let mut need_meta: usize = 0;
    let mut last_sent: Option<String> = None;

    while let Some(chunk_res) = stream.next().await {
        {
            let guard = ctrl.lock().await;
            if guard.session_id() != session_id {
                return;
            }
        }
        let Ok(chunk) = chunk_res else {
            break;
        };
        buf.extend_from_slice(&chunk);

        loop {
            if need_meta > 0 {
                if buf.len() < need_meta {
                    break;
                }
                let meta_bytes: Vec<u8> = buf.drain(..need_meta).collect();
                need_meta = 0;
                need_audio = metaint;

                let trimmed_end = meta_bytes
                    .iter()
                    .rposition(|&b| b != 0)
                    .map(|i| i + 1)
                    .unwrap_or(0);
                if trimmed_end > 0 {
                    let meta_str = String::from_utf8_lossy(&meta_bytes[..trimmed_end]);
                    if let Some(title) = parse_stream_title(&meta_str) {
                        if last_sent.as_deref() != Some(&title) {
                            last_sent = Some(title.clone());
                            on_track(session_id, Some(title));
                        }
                    }
                }
            } else if reading_len {
                if buf.is_empty() {
                    break;
                }
                let len_byte = buf.remove(0);
                reading_len = false;
                let mlen = (len_byte as usize) * 16;
                if mlen == 0 {
                    need_audio = metaint;
                } else {
                    need_meta = mlen;
                }
            } else {
                if buf.len() < need_audio {
                    need_audio -= buf.len();
                    buf.clear();
                    break;
                }
                buf.drain(..need_audio);
                need_audio = 0;
                reading_len = true;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{clean_now_playing, parse_stream_title};

    #[test]
    fn parses_standard_and_utf8_stream_titles() {
        assert_eq!(
            parse_stream_title("StreamTitle='PORTUGAL THE MAN - FEEL IT STILL';"),
            Some("PORTUGAL THE MAN - FEEL IT STILL".to_string())
        );
        assert_eq!(
            parse_stream_title("StreamTitle='Bestards 理想混蛋 - 大概也只能是思念';"),
            Some("Bestards 理想混蛋 - 大概也只能是思念".to_string())
        );
        assert_eq!(
            parse_stream_title("StreamTitle='Sounds From The Ground - Life's Casino';StreamUrl='https://x';"),
            Some("Sounds From The Ground - Life's Casino".to_string())
        );
    }

    #[test]
    fn ignores_empty_and_adw_preroll_metadata() {
        assert_eq!(parse_stream_title("StreamTitle='';"), None);
        assert_eq!(
            parse_stream_title("StreamTitle='';adw_ad='true';durationMilliseconds='12669';"),
            None
        );
    }

    #[test]
    fn parses_iheart_music_and_ignores_iheart_promos() {
        assert_eq!(
            clean_now_playing(
                r#"Sabrina Carpenter - text="Espresso" song_spot="M" MediaBaseId="2849102" itunesTrackId="174""#
            ),
            Some("Sabrina Carpenter - Espresso".to_string())
        );
        assert_eq!(
            clean_now_playing(
                r#"DFW's Hit Music - text="106.1 Kiss FM" song_spot="T" MediaBaseId="0" itunesTrackId="0" amgTrackId="0""#
            ),
            None
        );
        assert_eq!(
            parse_stream_title(
                r#"StreamTitle='Taylor Swift - text="Cruel Summer" song_spot="M" MediaBaseId="123"';"#
            ),
            Some("Taylor Swift - Cruel Summer".to_string())
        );
    }
}
