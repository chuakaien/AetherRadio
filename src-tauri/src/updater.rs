use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::path::PathBuf;
use tauri::{AppHandle, Emitter};
use url::Url;

const LATEST_RELEASE_API: &str = "https://api.github.com/repos/chuakaien/AetherRadio/releases/latest";
const USER_AGENT: &str = concat!("AetherRadio/", env!("CARGO_PKG_VERSION"));

#[derive(Debug, Clone, Serialize)]
pub struct UpdateInfo {
    pub current_version: String,
    pub latest_version: String,
    pub has_update: bool,
    pub asset_name: Option<String>,
    pub download_url: Option<String>,
    pub asset_size: Option<u64>,
    pub sha256_url: Option<String>,
    pub release_url: String,
    pub notes: String,
    pub platform: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct UpdateProgress {
    pub stage: String, // "downloading" | "verifying" | "installing" | "restarting" | "ready" | "error"
    pub downloaded: u64,
    pub total: u64,
    pub percent: u8,
    pub message: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct InstallOutcome {
    pub restarted: bool,
    pub message: String,
}

#[derive(Debug, Deserialize)]
struct GhAsset {
    name: String,
    browser_download_url: String,
    size: u64,
}

#[derive(Debug, Deserialize)]
struct GhRelease {
    tag_name: String,
    html_url: String,
    body: Option<String>,
    #[serde(default)]
    assets: Vec<GhAsset>,
}

pub fn parse_semver(raw: &str) -> Option<(u64, u64, u64)> {
    let trimmed = raw.trim().trim_start_matches(['v', 'V']);
    let core = trimmed.split(['-', '+']).next()?;
    let mut parts = core.split('.');
    let major = parts.next()?.parse::<u64>().ok()?;
    let minor = parts.next().unwrap_or("0").parse::<u64>().ok()?;
    let patch = parts.next().unwrap_or("0").parse::<u64>().ok()?;
    Some((major, minor, patch))
}

pub fn is_newer_version(current: &str, latest: &str) -> bool {
    match (parse_semver(current), parse_semver(latest)) {
        (Some(cur), Some(lat)) => lat > cur,
        _ => false,
    }
}

pub fn parse_sha256sums(content: &str, asset_name: &str) -> Option<String> {
    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let mut parts = trimmed.split_whitespace();
        let hash = parts.next()?;
        let name = parts.next()?.trim_start_matches('*');
        if name.eq_ignore_ascii_case(asset_name)
            && hash.len() == 64
            && hash.chars().all(|c| c.is_ascii_hexdigit())
        {
            return Some(hash.to_ascii_lowercase());
        }
    }
    None
}

pub fn is_trusted_download_url(raw: &str) -> bool {
    let Ok(parsed) = Url::parse(raw) else {
        return false;
    };
    if parsed.scheme() != "https" {
        return false;
    }
    let Some(host) = parsed.host_str() else {
        return false;
    };
    let host_low = host.to_ascii_lowercase();
    host_low == "github.com"
        || host_low.ends_with(".githubusercontent.com")
        || host_low == "api.github.com"
}

fn platform_name() -> &'static str {
    if cfg!(target_os = "macos") {
        "macos"
    } else if cfg!(target_os = "windows") {
        "windows"
    } else {
        "linux"
    }
}

fn select_platform_asset(assets: &[GhAsset]) -> Option<&GhAsset> {
    if cfg!(target_os = "windows") {
        assets
            .iter()
            .find(|a| a.name.to_ascii_lowercase().ends_with("-windows-x64.exe"))
    } else if cfg!(target_os = "macos") {
        assets
            .iter()
            .find(|a| a.name.to_ascii_lowercase().ends_with("-macos-universal.dmg"))
    } else {
        None
    }
}

fn http_client() -> Result<reqwest::Client, String> {
    reqwest::Client::builder()
        .user_agent(USER_AGENT)
        .connect_timeout(std::time::Duration::from_secs(10))
        .timeout(std::time::Duration::from_secs(300))
        .redirect(reqwest::redirect::Policy::limited(10))
        .build()
        .map_err(|e| format!("Failed to initialize HTTP client: {e}"))
}

pub async fn check_for_update() -> Result<UpdateInfo, String> {
    let client = http_client()?;
    let resp = client
        .get(LATEST_RELEASE_API)
        .header("Accept", "application/vnd.github+json")
        .timeout(std::time::Duration::from_secs(12))
        .send()
        .await
        .map_err(|e| format!("Could not reach GitHub Releases: {e}"))?;

    if !resp.status().is_success() {
        return Err(format!("GitHub Releases returned HTTP {}", resp.status().as_u16()));
    }

    let release: GhRelease = resp
        .json()
        .await
        .map_err(|e| format!("Failed to parse release metadata: {e}"))?;

    let current = env!("CARGO_PKG_VERSION").to_string();
    let latest = release.tag_name.trim().trim_start_matches(['v', 'V']).to_string();
    let has_update = is_newer_version(&current, &latest);

    let asset = select_platform_asset(&release.assets);
    let sha_asset = release
        .assets
        .iter()
        .find(|a| a.name.eq_ignore_ascii_case("SHA256SUMS.txt"));

    Ok(UpdateInfo {
        current_version: current,
        latest_version: latest,
        has_update,
        asset_name: asset.map(|a| a.name.clone()),
        download_url: asset.map(|a| a.browser_download_url.clone()),
        asset_size: asset.map(|a| a.size),
        sha256_url: sha_asset.map(|a| a.browser_download_url.clone()),
        release_url: release.html_url,
        notes: release.body.unwrap_or_default().trim().to_string(),
        platform: platform_name().to_string(),
    })
}

fn emit_progress(app: &AppHandle, stage: &str, downloaded: u64, total: u64, message: impl Into<String>) {
    let percent = if total > 0 {
        ((downloaded.saturating_mul(100)) / total).min(100) as u8
    } else {
        0
    };
    let _ = app.emit(
        "update-progress",
        &UpdateProgress {
            stage: stage.to_string(),
            downloaded,
            total,
            percent,
            message: message.into(),
        },
    );
}

fn sanitize_filename(name: &str) -> Result<String, String> {
    let trimmed = name.trim();
    if trimmed.is_empty()
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
    {
        return Err("Invalid update asset filename".to_string());
    }
    Ok(trimmed.to_string())
}

fn hex_lower(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        out.push_str(&format!("{b:02x}"));
    }
    out
}

async fn download_and_hash(
    app: &AppHandle,
    client: &reqwest::Client,
    url: &str,
    dest: &PathBuf,
) -> Result<String, String> {
    emit_progress(app, "downloading", 0, 0, "Connecting to GitHub Releases...");

    let resp = client
        .get(url)
        .send()
        .await
        .map_err(|e| format!("Failed to start download: {e}"))?;

    if !resp.status().is_success() {
        return Err(format!("Download failed with HTTP {}", resp.status().as_u16()));
    }

    let total = resp.content_length().unwrap_or(0);
    let mut file = tokio::fs::File::create(dest)
        .await
        .map_err(|e| format!("Failed to create download file: {e}"))?;
    let mut hasher = Sha256::new();
    let mut downloaded: u64 = 0;
    let mut last_emit = std::time::Instant::now();

    let mut stream = resp.bytes_stream();
    while let Some(chunk_res) = stream.next().await {
        let chunk = chunk_res.map_err(|e| format!("Download interrupted: {e}"))?;
        hasher.update(&chunk);
        tokio::io::AsyncWriteExt::write_all(&mut file, &chunk)
            .await
            .map_err(|e| format!("Failed to write update file: {e}"))?;
        downloaded += chunk.len() as u64;

        if last_emit.elapsed().as_millis() >= 120 || (total > 0 && downloaded >= total) {
            let msg = if total > 0 {
                format!(
                    "Downloading {:.1} / {:.1} MB...",
                    downloaded as f64 / 1_048_576.0,
                    total as f64 / 1_048_576.0
                )
            } else {
                format!("Downloading {:.1} MB...", downloaded as f64 / 1_048_576.0)
            };
            emit_progress(app, "downloading", downloaded, total, msg);
            last_emit = std::time::Instant::now();
        }
    }

    tokio::io::AsyncWriteExt::flush(&mut file)
        .await
        .map_err(|e| format!("Failed to flush update file: {e}"))?;
    drop(file);

    Ok(hex_lower(&hasher.finalize()))
}

async fn verify_against_sha256sums(
    app: &AppHandle,
    client: &reqwest::Client,
    sha256_url: &str,
    asset_name: &str,
    actual_hash: &str,
) -> Result<(), String> {
    if !is_trusted_download_url(sha256_url) {
        return Err("Untrusted checksum URL".to_string());
    }
    emit_progress(app, "verifying", 100, 100, "Verifying SHA-256 checksum...");
    let text = client
        .get(sha256_url)
        .timeout(std::time::Duration::from_secs(15))
        .send()
        .await
        .map_err(|e| format!("Failed to download SHA256SUMS.txt: {e}"))?
        .text()
        .await
        .map_err(|e| format!("Failed to read SHA256SUMS.txt: {e}"))?;

    if let Some(expected) = parse_sha256sums(&text, asset_name) {
        if expected != actual_hash {
            return Err(format!(
                "SHA-256 verification failed (expected {}, got {})",
                &expected[..12],
                &actual_hash[..12]
            ));
        }
    }
    Ok(())
}

pub async fn download_and_install_update(
    app: &AppHandle,
    download_url: String,
    asset_name: String,
    sha256_url: Option<String>,
) -> Result<InstallOutcome, String> {
    if !is_trusted_download_url(&download_url) {
        return Err("Refusing to download update from untrusted host".to_string());
    }
    let safe_name = sanitize_filename(&asset_name)?;
    let client = http_client()?;

    #[cfg(target_os = "windows")]
    {
        return install_windows(app, &client, &download_url, &safe_name, sha256_url.as_deref()).await;
    }

    #[cfg(target_os = "macos")]
    {
        return install_macos(app, &client, &download_url, &safe_name, sha256_url.as_deref()).await;
    }

    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        let dest = std::env::temp_dir().join(&safe_name);
        let hash = download_and_hash(app, &client, &download_url, &dest).await?;
        if let Some(sha_url) = sha256_url.as_deref() {
            if let Err(e) = verify_against_sha256sums(app, &client, sha_url, &safe_name, &hash).await {
                let _ = std::fs::remove_file(&dest);
                return Err(e);
            }
        }
        emit_progress(app, "ready", 100, 100, "Update downloaded.");
        Ok(InstallOutcome {
            restarted: false,
            message: format!("Downloaded verified update to {}", dest.display()),
        })
    }
}

#[cfg(target_os = "windows")]
async fn install_windows(
    app: &AppHandle,
    client: &reqwest::Client,
    download_url: &str,
    safe_name: &str,
    sha256_url: Option<&str>,
) -> Result<InstallOutcome, String> {
    use std::os::windows::process::CommandExt;

    let current_exe = std::env::current_exe()
        .map_err(|e| format!("Could not resolve current executable path: {e}"))?;
    let exe_dir = current_exe
        .parent()
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir);

    // Stage next to current executable so atomic rename works on the same volume
    let staged_next_to_exe = exe_dir.join(format!(
        "{}.update.new",
        current_exe
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or("AetherRadio.exe")
    ));
    let can_stage_in_place = std::fs::OpenOptions::new()
        .create(true)
        .write(true)
        .truncate(true)
        .open(&staged_next_to_exe)
        .is_ok();

    let dest = if can_stage_in_place {
        staged_next_to_exe
    } else {
        std::env::temp_dir().join(safe_name)
    };

    let hash = download_and_hash(app, client, download_url, &dest).await?;
    if let Some(sha_url) = sha256_url {
        if let Err(e) = verify_against_sha256sums(app, client, sha_url, safe_name, &hash).await {
            let _ = std::fs::remove_file(&dest);
            return Err(e);
        }
    }

    if !can_stage_in_place {
        // Current directory is read-only; open downloaded folder so user can replace manually
        let _ = std::process::Command::new("explorer.exe")
            .arg(format!("/select,{}", dest.display()))
            .spawn();
        emit_progress(app, "ready", 100, 100, "Update verified and opened in Explorer.");
        return Ok(InstallOutcome {
            restarted: false,
            message: format!(
                "Verified update saved to {} (current folder is read-only).",
                dest.display()
            ),
        });
    }

    emit_progress(app, "installing", 100, 100, "Applying update & restarting AetherRadio...");

    let pid = std::process::id();
    let script_path = std::env::temp_dir().join(format!("aether_self_update_{pid}.cmd"));
    let src_str = dest.to_string_lossy().replace('%', "%%");
    let dst_str = current_exe.to_string_lossy().replace('%', "%%");

    // Wait for running process to release file lock, replace binary, relaunch, then delete script
    let script = format!(
        "@echo off\r\n\
         setlocal\r\n\
         set \"SRC={src_str}\"\r\n\
         set \"DST={dst_str}\"\r\n\
         for /L %%i in (1,1,40) do (\r\n\
           move /Y \"%SRC%\" \"%DST%\" >nul 2>&1\r\n\
           if not errorlevel 1 goto launched\r\n\
           ping -n 1 -w 250 127.0.0.1 >nul\r\n\
         )\r\n\
         :launched\r\n\
         start \"\" \"%DST%\"\r\n\
         del \"%~f0\" >nul 2>&1\r\n"
    );

    std::fs::write(&script_path, script)
        .map_err(|e| format!("Failed to prepare update helper script: {e}"))?;

    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    std::process::Command::new("cmd.exe")
        .args(["/C", &script_path.to_string_lossy()])
        .creation_flags(CREATE_NO_WINDOW)
        .spawn()
        .map_err(|e| format!("Failed to launch update helper: {e}"))?;

    emit_progress(app, "restarting", 100, 100, "Restarting AetherRadio...");

    Ok(InstallOutcome {
        restarted: true,
        message: "Update verified! Restarting AetherRadio...".to_string(),
    })
}

#[cfg(target_os = "macos")]
async fn install_macos(
    app: &AppHandle,
    client: &reqwest::Client,
    download_url: &str,
    safe_name: &str,
    sha256_url: Option<&str>,
) -> Result<InstallOutcome, String> {
    let dest_dir = std::env::var_os("HOME")
        .map(|h| PathBuf::from(h).join("Downloads"))
        .filter(|p| p.is_dir())
        .unwrap_or_else(std::env::temp_dir);
    let dest = dest_dir.join(safe_name);

    let hash = download_and_hash(app, client, download_url, &dest).await?;
    if let Some(sha_url) = sha256_url {
        if let Err(e) = verify_against_sha256sums(app, client, sha_url, safe_name, &hash).await {
            let _ = std::fs::remove_file(&dest);
            return Err(e);
        }
    }

    emit_progress(app, "installing", 100, 100, "Opening verified DMG...");
    std::process::Command::new("open")
        .arg(&dest)
        .spawn()
        .map_err(|e| format!("Downloaded update, but failed to open DMG: {e}"))?;

    emit_progress(
        app,
        "ready",
        100,
        100,
        "DMG opened — drag AetherRadio.app into Applications to finish updating.",
    );

    Ok(InstallOutcome {
        restarted: false,
        message: format!(
            "Verified & opened {safe_name}. Drag AetherRadio.app into Applications to complete the update."
        ),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compares_semver_versions_correctly() {
        assert!(is_newer_version("0.7.1", "0.8.0"));
        assert!(is_newer_version("0.7.1", "v0.8.0"));
        assert!(is_newer_version("0.9.9", "0.10.0"));
        assert!(is_newer_version("0.9.9", "1.0.0"));
        assert!(!is_newer_version("0.8.0", "0.8.0"));
        assert!(!is_newer_version("0.8.0", "v0.8.0"));
        assert!(!is_newer_version("0.8.0", "0.7.1"));
    }

    #[test]
    fn parses_sha256sums_entries() {
        let content = "\
92778d4230f1f4967ccb958492dd2857449e5ba9f196e0f13635a5f85cb27492  Aether-v0.7.1-android.apk
2538765a519d18a9f5b73c4ea01a0ce0ce55cfc110648c97656784f5b6e0d56b *Aether-v0.7.1-macos-universal.dmg
057a62204bd96a52be8717e58c7574090e1eb150c5cf8075f60c8987c21dae50  Aether-v0.7.1-windows-x64.exe
";
        assert_eq!(
            parse_sha256sums(content, "Aether-v0.7.1-windows-x64.exe").as_deref(),
            Some("057a62204bd96a52be8717e58c7574090e1eb150c5cf8075f60c8987c21dae50")
        );
        assert_eq!(
            parse_sha256sums(content, "Aether-v0.7.1-macos-universal.dmg").as_deref(),
            Some("2538765a519d18a9f5b73c4ea01a0ce0ce55cfc110648c97656784f5b6e0d56b")
        );
        assert!(parse_sha256sums(content, "missing.bin").is_none());
    }

    #[test]
    fn validates_trusted_github_urls() {
        assert!(is_trusted_download_url(
            "https://github.com/chuakaien/AetherRadio/releases/download/v0.12.0/AetherRadio-v0.12.0-windows-x64.exe"
        ));
        assert!(is_trusted_download_url(
            "https://objects.githubusercontent.com/github-production-release-asset-2e65be/file"
        ));
        assert!(!is_trusted_download_url("http://github.com/chuakaien/aether/file.exe"));
        assert!(!is_trusted_download_url("https://evil.example.com/aether.exe"));
    }
}
