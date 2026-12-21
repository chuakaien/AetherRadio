use serde::{Deserialize, Serialize};
use std::fs;
use std::path::PathBuf;
use tauri::{AppHandle, Manager};

const DEFAULT_STATIONS_JSON: &str = include_str!("../../stations.json");

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Station {
    pub id: String,
    pub name: String,
    pub location: String,
    pub country: String,
    pub language: String,
    pub genre: String,
    pub format: String,
    pub url: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub homepage: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub logo: Option<String>,
    #[serde(default)]
    pub custom: bool,
    #[serde(default)]
    pub top40: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct StationsFile {
    stations: Vec<Station>,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UserSettings {
    pub volume: i32,
    pub muted: bool,
    pub widget_on_minimize: bool,
    pub last_station_id: Option<String>,
    #[serde(default)]
    pub widget_x: Option<i32>,
    #[serde(default)]
    pub widget_y: Option<i32>,
    #[serde(default = "default_true")]
    pub auto_level: bool,
}

impl Default for UserSettings {
    fn default() -> Self {
        Self {
            volume: 80,
            muted: false,
            widget_on_minimize: true,
            last_station_id: None,
            widget_x: None,
            widget_y: None,
            auto_level: true,
        }
    }
}

fn data_dir(app: &AppHandle) -> PathBuf {
    let dir = app
        .path()
        .app_data_dir()
        .unwrap_or_else(|_| PathBuf::from("."));
    let _ = fs::create_dir_all(&dir);
    dir
}

pub fn load_default_stations() -> Vec<Station> {
    serde_json::from_str::<StationsFile>(DEFAULT_STATIONS_JSON)
        .map(|f| f.stations)
        .unwrap_or_default()
}

pub fn load_custom_stations(app: &AppHandle) -> Vec<Station> {
    let path = data_dir(app).join("custom_stations.json");
    fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<Vec<Station>>(&raw).ok())
        .unwrap_or_default()
}

pub fn save_custom_stations(app: &AppHandle, stations: &[Station]) {
    let path = data_dir(app).join("custom_stations.json");
    if let Ok(json) = serde_json::to_string_pretty(stations) {
        let _ = fs::write(path, json);
    }
}

pub fn load_all_stations(app: &AppHandle) -> Vec<Station> {
    let mut all = load_default_stations();
    for mut s in load_custom_stations(app) {
        s.custom = true;
        if let Some(existing) = all.iter_mut().find(|x| x.id == s.id) {
            *existing = s;
        } else {
            all.push(s);
        }
    }
    all
}

pub fn load_favorites(app: &AppHandle) -> Vec<String> {
    let path = data_dir(app).join("favorites.json");
    fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<Vec<String>>(&raw).ok())
        .unwrap_or_else(|| {
            vec![
                "yes-933".to_string(),
                "class-95".to_string(),
                "987".to_string(),
                "kiis-1011".to_string(),
                "somafm-groove".to_string(),
            ]
        })
}

pub fn save_favorites(app: &AppHandle, favs: &[String]) {
    let path = data_dir(app).join("favorites.json");
    if let Ok(json) = serde_json::to_string_pretty(favs) {
        let _ = fs::write(path, json);
    }
}

pub fn load_settings(app: &AppHandle) -> UserSettings {
    let path = data_dir(app).join("settings.json");
    fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<UserSettings>(&raw).ok())
        .unwrap_or_default()
}

pub fn save_settings(app: &AppHandle, settings: &UserSettings) {
    let path = data_dir(app).join("settings.json");
    if let Ok(json) = serde_json::to_string_pretty(settings) {
        let _ = fs::write(path, json);
    }
}

#[derive(Debug, Deserialize)]
struct RbStation {
    stationuuid: String,
    name: String,
    url_resolved: Option<String>,
    url: String,
    homepage: Option<String>,
    favicon: Option<String>,
    countrycode: Option<String>,
    country: Option<String>,
    state: Option<String>,
    language: Option<String>,
    tags: Option<String>,
    codec: Option<String>,
    bitrate: Option<i32>,
}

fn title_case(s: &str) -> String {
    s.split_whitespace()
        .map(|w| {
            let clean = w.trim();
            match clean.to_ascii_lowercase().as_str() {
                "bbc" => "BBC".to_string(),
                "npr" => "NPR".to_string(),
                "nhk" => "NHK".to_string(),
                "cna" => "CNA".to_string(),
                "cnn" => "CNN".to_string(),
                "abc" => "ABC".to_string(),
                "rthk" => "RTHK".to_string(),
                "icrt" => "ICRT".to_string(),
                "edm" => "EDM".to_string(),
                "r&b" | "rnb" => "R&B".to_string(),
                "fm" => "FM".to_string(),
                "am" => "AM".to_string(),
                "dj" => "DJ".to_string(),
                "uk" => "UK".to_string(),
                "us" => "US".to_string(),
                "usa" => "USA".to_string(),
                "ost" => "OST".to_string(),
                "k-pop" | "kpop" => "K-Pop".to_string(),
                "j-pop" | "jpop" => "J-Pop".to_string(),
                "c-pop" | "cpop" => "C-Pop".to_string(),
                _ => {
                    let mut c = clean.chars();
                    match c.next() {
                        None => String::new(),
                        Some(first) => {
                            first.to_uppercase().collect::<String>() + &c.as_str().to_lowercase()
                        }
                    }
                }
            }
        })
        .collect::<Vec<_>>()
        .join(" ")
}

fn normalize_country_name(raw: &str, cc: &str) -> String {
    match cc {
        "GB" | "UK" => return "United Kingdom".to_string(),
        "US" => return "United States".to_string(),
        "RU" => return "Russia".to_string(),
        "KR" => return "South Korea".to_string(),
        "KP" => return "North Korea".to_string(),
        "TW" => return "Taiwan".to_string(),
        "HK" => return "Hong Kong".to_string(),
        "MO" => return "Macau".to_string(),
        "AE" => return "UAE".to_string(),
        "NL" => return "Netherlands".to_string(),
        "PH" => return "Philippines".to_string(),
        "CZ" => return "Czechia".to_string(),
        "VN" => return "Vietnam".to_string(),
        "IR" => return "Iran".to_string(),
        "VE" => return "Venezuela".to_string(),
        "BO" => return "Bolivia".to_string(),
        "TZ" => return "Tanzania".to_string(),
        _ => {}
    }
    let trimmed = raw.trim();
    let stripped = trimmed
        .strip_prefix("The ")
        .or_else(|| trimmed.strip_prefix("the "))
        .unwrap_or(trimmed);
    stripped.to_string()
}

pub async fn search_radio_browser(
    query: Option<String>,
    country_code: Option<String>,
) -> Result<Vec<Station>, String> {
    let client = reqwest::Client::builder()
        .user_agent(concat!("AetherRadio/", env!("CARGO_PKG_VERSION")))
        .timeout(std::time::Duration::from_secs(10))
        .build()
        .map_err(|e| e.to_string())?;

    let mut params = vec![
        ("hidebroken", "true".to_string()),
        ("order", "clickcount".to_string()),
        ("reverse", "true".to_string()),
        ("limit", "40".to_string()),
    ];
    if let Some(q) = query.filter(|s| !s.trim().is_empty()) {
        params.push(("name", q.trim().to_string()));
    }
    if let Some(cc) = country_code.filter(|s| !s.trim().is_empty() && s != "ALL") {
        params.push(("countrycode", cc.trim().to_uppercase()));
    }

    let resp = client
        .get("https://de1.api.radio-browser.info/json/stations/search")
        .query(&params)
        .send()
        .await
        .map_err(|e| format!("Failed to reach Radio Browser: {e}"))?;

    let rows: Vec<RbStation> = resp
        .json()
        .await
        .map_err(|e| format!("Failed to parse Radio Browser response: {e}"))?;

    let stations = rows
        .into_iter()
        .filter_map(|r| {
            let stream_url = r
                .url_resolved
                .filter(|u| !u.trim().is_empty())
                .unwrap_or(r.url);
            if stream_url.trim().is_empty() {
                return None;
            }
            let cc = r
                .countrycode
                .unwrap_or_default()
                .trim()
                .to_uppercase();
            if cc == "IN" {
                return None;
            }
            let lang_check = r.language.as_deref().unwrap_or("").to_ascii_lowercase();
            if lang_check.contains("hindi")
                || lang_check.contains("tamil")
                || lang_check.contains("punjabi")
                || lang_check.contains("telugu")
                || lang_check.contains("malayalam")
                || lang_check.contains("indian")
            {
                return None;
            }
            let state = r.state.unwrap_or_default().trim().to_string();
            let country_name = normalize_country_name(&r.country.unwrap_or_default(), &cc);
            let location = if !state.is_empty() && state.chars().count() <= 28 && !cc.is_empty() {
                format!("{state}, {cc}")
            } else if !country_name.is_empty() && !cc.is_empty() {
                format!("{country_name}, {cc}")
            } else if !cc.is_empty() {
                cc.clone()
            } else {
                "Global".to_string()
            };

            let lang_raw = r.language.unwrap_or_default();
            let language = lang_raw
                .split(',')
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .take(2)
                .map(title_case)
                .collect::<Vec<_>>()
                .join(" / ");
            let language = if language.is_empty() {
                "Unknown".to_string()
            } else {
                language
            };

            let genre = r
                .tags
                .unwrap_or_default()
                .split(',')
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .take(2)
                .map(title_case)
                .collect::<Vec<_>>()
                .join(" / ");
            let genre = if genre.is_empty() {
                "Radio".to_string()
            } else {
                genre
            };

            let codec = r.codec.unwrap_or_else(|| "STREAM".to_string());
            let br = r.bitrate.unwrap_or(0);
            let format = if br > 0 {
                format!("{codec} {br}k")
            } else if codec == "UNKNOWN" || codec.is_empty() {
                "Stream".to_string()
            } else {
                codec
            };

            let homepage = r
                .homepage
                .map(|h| h.trim().to_string())
                .filter(|h| !h.is_empty());

            let logo = r
                .favicon
                .map(|u| u.trim().to_string())
                .filter(|u| {
                    let low = u.split('?').next().unwrap_or("").to_ascii_lowercase();
                    (u.starts_with("https://") || u.starts_with("http://"))
                        && !low.ends_with(".svg")
                        && !low.ends_with(".ico")
                });

            Some(Station {
                id: format!("rb-{}", r.stationuuid),
                name: r.name.trim().to_string(),
                location,
                country: if cc.is_empty() { "GL".to_string() } else { cc },
                language,
                genre,
                format,
                url: stream_url,
                homepage,
                logo,
                custom: false,
                top40: false,
            })
        })
        .collect();

    Ok(stations)
}

pub fn normalize_stream_url(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let Ok(parsed) = url::Url::parse(trimmed) else {
        return trimmed
            .to_ascii_lowercase()
            .trim_start_matches("https://")
            .trim_start_matches("http://")
            .trim_end_matches('/')
            .to_string();
    };
    let Some(host_raw) = parsed.host_str() else {
        return trimmed.to_ascii_lowercase();
    };
    let host = host_raw.to_ascii_lowercase();
    let host = host.strip_prefix("www.").unwrap_or(&host);
    let port = match (parsed.scheme(), parsed.port()) {
        ("http", Some(80)) | ("https", Some(443)) | (_, None) => String::new(),
        (_, Some(p)) => format!(":{p}"),
    };
    let path = parsed.path().trim_end_matches('/').to_ascii_lowercase();
    let mut kept: Vec<String> = parsed
        .query_pairs()
        .filter_map(|(k, v)| {
            let lk = k.to_ascii_lowercase();
            let volatile = matches!(
                lk.as_str(),
                "listenerid"
                    | "awparams"
                    | "dist"
                    | "source"
                    | "src"
                    | "utm_source"
                    | "utm_medium"
                    | "utm_campaign"
                    | "_"
            ) || lk.starts_with("aw_0_1st.");
            if volatile {
                None
            } else {
                Some(format!("{lk}={v}"))
            }
        })
        .collect();
    kept.sort();
    let qs = if kept.is_empty() {
        String::new()
    } else {
        format!("?{}", kept.join("&"))
    };
    format!("{host}{port}{path}{qs}")
}

fn build_heal_queries(station_name: &str) -> Vec<String> {
    let raw = station_name.trim();
    if raw.is_empty() {
        return Vec::new();
    }
    let mut out: Vec<String> = Vec::new();
    let mut push_unique = |s: String| {
        let t = s.trim().to_string();
        if !t.is_empty() && !out.iter().any(|x| x.eq_ignore_ascii_case(&t)) {
            out.push(t);
        }
    };

    // Split out parenthetical bilingual name e.g. "POP Radio 91.7 (台北流行音樂廣播)"
    if let (Some(open), Some(close)) = (raw.find('('), raw.rfind(')')) {
        if close > open {
            let outside = format!("{} {}", raw[..open].trim(), raw[close + 1..].trim())
                .trim()
                .to_string();
            let inside = raw[open + 1..close].trim().to_string();
            if outside.chars().count() >= 3 {
                push_unique(outside.clone());
            }
            if inside.chars().count() >= 2 {
                push_unique(inside);
            }
            if let Some(first) = outside.split_whitespace().next() {
                if first.chars().count() >= 4 {
                    push_unique(first.to_string());
                }
            }
        }
    } else {
        if raw.chars().count() >= 3 {
            push_unique(raw.to_string());
        }
        if let Some(first) = raw.split_whitespace().next() {
            if first.chars().count() >= 4 {
                push_unique(first.to_string());
            }
        }
    }
    out
}

/// Queries Radio Browser for a live replacement stream URL when a station's URL fails.
/// Filters out the failing normalized URL so we always try a genuinely different live feed.
pub async fn find_replacement_stream_url(station: &Station) -> Option<String> {
    let bad_key = normalize_stream_url(&station.url);
    let queries = build_heal_queries(&station.name);
    let cc = {
        let c = station.country.trim().to_uppercase();
        if c.len() == 2 && c != "GL" {
            Some(c)
        } else {
            None
        }
    };

    for q in &queries {
        if let Ok(rows) = search_radio_browser(Some(q.clone()), cc.clone()).await {
            if let Some(pick) = rows.into_iter().find(|cand| {
                let ck = normalize_stream_url(&cand.url);
                !ck.is_empty() && ck != bad_key
            }) {
                return Some(pick.url);
            }
        }
    }
    if cc.is_some() {
        for q in &queries {
            if let Ok(rows) = search_radio_browser(Some(q.clone()), None).await {
                if let Some(pick) = rows.into_iter().find(|cand| {
                    let ck = normalize_stream_url(&cand.url);
                    !ck.is_empty() && ck != bad_key
                }) {
                    return Some(pick.url);
                }
            }
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::{
        build_heal_queries, load_default_stations, normalize_country_name, normalize_stream_url,
        title_case,
    };

    #[test]
    fn normalizes_stream_urls_and_builds_heal_queries() {
        assert_eq!(
            normalize_stream_url("https://www.Example.com:443/live/stream/?listenerid=abc&awparams=1"),
            normalize_stream_url("http://example.com:80/live/stream")
        );
        assert_eq!(
            normalize_stream_url("http://202.39.43.67:1935/live/RA000080/chunklist.m3u8"),
            "202.39.43.67:1935/live/ra000080/chunklist.m3u8"
        );
        let q = build_heal_queries("POP Radio 91.7 (台北流行音樂廣播)");
        assert!(q.iter().any(|s| s == "POP Radio 91.7"));
        assert!(q.iter().any(|s| s == "台北流行音樂廣播"));
    }

    #[test]
    fn normalizes_verbose_countries_and_acronyms() {
        assert_eq!(
            normalize_country_name("The United Kingdom Of Great Britain And Northern Ireland", "GB"),
            "United Kingdom"
        );
        assert_eq!(
            normalize_country_name("The United States Of America", "US"),
            "United States"
        );
        assert_eq!(title_case("bbc"), "BBC");
        assert_eq!(title_case("kpop / edm"), "K-Pop / EDM");
    }

    #[test]
    fn default_stations_catalog_is_valid() {
        let stations = load_default_stations();
        assert!(stations.len() >= 108, "expected >= 108 curated stations");
        let sg_count = stations.iter().filter(|s| s.country == "SG").count();
        assert!(sg_count >= 23, "expected >= 23 Singapore stations");
        let sh_count = stations
            .iter()
            .filter(|s| s.location.contains("Shanghai"))
            .count();
        assert!(sh_count >= 8, "expected >= 8 Shanghai stations");
        let top40_count = stations.iter().filter(|s| s.top40).count();
        assert!(top40_count >= 20, "expected >= 20 Top 40 stations");
        let mut ids = std::collections::HashSet::new();
        for st in &stations {
            assert!(!st.id.trim().is_empty());
            assert!(ids.insert(st.id.clone()), "duplicate station id: {}", st.id);
            assert!(!st.name.trim().is_empty());
            assert!(!st.location.trim().is_empty());
            assert!(!st.language.trim().is_empty());
            assert_ne!(st.country, "IN");
            let lang_low = st.language.to_ascii_lowercase();
            assert!(!lang_low.contains("hindi") && !lang_low.contains("tamil"));
            assert!(st.url.starts_with("http://") || st.url.starts_with("https://"));
        }
    }
}
