use futures_util::StreamExt;
use std::collections::HashMap;
use std::sync::atomic::{AtomicU32, AtomicU64, Ordering};
use std::sync::Arc;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use url::Url;

#[derive(Default)]
pub struct ProxyTelemetry {
    active_session: AtomicU64,
    read_bytes: AtomicU64,
    stream_kbps: AtomicU32,
}

impl ProxyTelemetry {
    pub fn reset_session(&self, session_id: u64) {
        self.active_session.store(session_id, Ordering::SeqCst);
        self.read_bytes.store(0, Ordering::SeqCst);
        self.stream_kbps.store(0, Ordering::SeqCst);
    }

    pub fn stop_session(&self, next_session_id: u64) {
        self.active_session.store(next_session_id, Ordering::SeqCst);
        self.read_bytes.store(0, Ordering::SeqCst);
        self.stream_kbps.store(0, Ordering::SeqCst);
    }

    pub fn add_bytes(&self, session_id: u64, n: u64) {
        if self.active_session.load(Ordering::Relaxed) == session_id {
            self.read_bytes.fetch_add(n, Ordering::Relaxed);
        }
    }

    pub fn set_kbps(&self, session_id: u64, kbps: u32) {
        if kbps > 0 && self.active_session.load(Ordering::Relaxed) == session_id {
            self.stream_kbps.store(kbps, Ordering::Relaxed);
        }
    }

    pub fn snapshot(&self, session_id: u64) -> (u64, Option<u32>) {
        if self.active_session.load(Ordering::Relaxed) != session_id {
            return (0, None);
        }
        let bytes = self.read_bytes.load(Ordering::Relaxed);
        let kbps = self.stream_kbps.load(Ordering::Relaxed);
        (bytes, if kbps > 0 { Some(kbps) } else { None })
    }

    pub fn is_active(&self, session_id: u64) -> bool {
        self.active_session.load(Ordering::Relaxed) == session_id
    }
}

#[derive(Clone)]
pub struct StreamProxy {
    pub port: u16,
    token: String,
    pub telemetry: Arc<ProxyTelemetry>,
}

impl StreamProxy {
    pub fn bind() -> Result<(Self, std::net::TcpListener), String> {
        let std_listener = std::net::TcpListener::bind("127.0.0.1:0")
            .map_err(|e| format!("Failed to bind local stream proxy: {e}"))?;
        std_listener
            .set_nonblocking(true)
            .map_err(|e| format!("Failed to configure proxy socket: {e}"))?;
        let port = std_listener
            .local_addr()
            .map_err(|e| format!("Failed to read proxy address: {e}"))?
            .port();

        let token = generate_token();
        let telemetry = Arc::new(ProxyTelemetry::default());

        Ok((
            Self {
                port,
                token,
                telemetry,
            },
            std_listener,
        ))
    }

    pub fn spawn_server(&self, std_listener: std::net::TcpListener) {
        let srv_token = self.token.clone();
        let srv_telemetry = self.telemetry.clone();
        let proxy_origin = format!("http://127.0.0.1:{}", self.port);

        tauri::async_runtime::spawn(async move {
            let Ok(client) = reqwest::Client::builder()
                .user_agent(concat!("Pureband/", env!("CARGO_PKG_VERSION")))
                .connect_timeout(std::time::Duration::from_secs(10))
                .redirect(reqwest::redirect::Policy::limited(10))
                .build()
            else {
                return;
            };
            let Ok(listener) = TcpListener::from_std(std_listener) else {
                return;
            };
            loop {
                let Ok((socket, _)) = listener.accept().await else {
                    continue;
                };
                let c = client.clone();
                let tok = srv_token.clone();
                let tel = srv_telemetry.clone();
                let origin = proxy_origin.clone();
                tauri::async_runtime::spawn(async move {
                    let _ = handle_connection(socket, c, tok, origin, tel).await;
                });
            }
        });
    }

    pub fn build_url(&self, session_id: u64, target_url: &str) -> String {
        format!(
            "http://127.0.0.1:{}/stream?t={}&sid={}&u={}",
            self.port,
            self.token,
            session_id,
            percent_encode(target_url)
        )
    }
}

fn generate_token() -> String {
    use std::collections::hash_map::RandomState;
    use std::hash::{BuildHasher, Hasher};
    let mut out = String::with_capacity(32);
    for i in 0..2u64 {
        let mut h = RandomState::new().build_hasher();
        h.write_u64(i);
        h.write_u32(std::process::id());
        if let Ok(d) = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH) {
            h.write_u128(d.as_nanos());
        }
        out.push_str(&format!("{:016x}", h.finish()));
    }
    out
}

pub fn percent_encode(input: &str) -> String {
    let mut out = String::with_capacity(input.len() * 2);
    for &b in input.as_bytes() {
        let safe = b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~');
        if safe {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

pub fn percent_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(hex) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                if let Ok(val) = u8::from_str_radix(hex, 16) {
                    out.push(val);
                    i += 3;
                    continue;
                }
            }
        } else if bytes[i] == b'+' {
            out.push(b' ');
            i += 1;
            continue;
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn parse_query(query: &str) -> HashMap<String, String> {
    let mut map = HashMap::new();
    for pair in query.split('&') {
        if pair.is_empty() {
            continue;
        }
        if let Some((k, v)) = pair.split_once('=') {
            map.insert(percent_decode(k), percent_decode(v));
        }
    }
    map
}

fn parse_icy_bitrate(headers: &reqwest::header::HeaderMap) -> Option<u32> {
    if let Some(v) = headers.get("icy-br").and_then(|v| v.to_str().ok()) {
        if let Ok(n) = v.trim().parse::<f32>() {
            if n > 0.0 {
                return Some(n.round() as u32);
            }
        }
    }
    if let Some(info) = headers.get("ice-audio-info").and_then(|v| v.to_str().ok()) {
        for part in info.split(';') {
            if let Some((k, v)) = part.split_once('=') {
                if k.trim().eq_ignore_ascii_case("bitrate")
                    || k.trim().eq_ignore_ascii_case("ice-bitrate")
                {
                    if let Ok(n) = v.trim().parse::<u32>() {
                        if n > 0 {
                            return Some(n);
                        }
                    }
                }
            }
        }
    }
    None
}

fn normalize_content_type(raw: &str, final_url: &Url) -> String {
    let lower = raw.trim().to_ascii_lowercase();
    if lower.starts_with("audio/aacp") || lower.starts_with("audio/x-aac") {
        return "audio/aac".to_string();
    }
    if lower.is_empty() || lower.starts_with("application/octet-stream") {
        let p = final_url.path().to_ascii_lowercase();
        if p.ends_with(".mp3") {
            return "audio/mpeg".to_string();
        }
        return "audio/aac".to_string();
    }
    raw.to_string()
}

fn is_hls_content(content_type: &str, final_url: &Url) -> bool {
    let ct = content_type.to_ascii_lowercase();
    if ct.contains("mpegurl") || ct.contains("vnd.apple.mpegurl") {
        return true;
    }
    final_url.path().to_ascii_lowercase().ends_with(".m3u8")
}

fn proxy_entry_url(proxy_origin: &str, token: &str, session_id: u64, resolved: &str) -> String {
    format!(
        "{proxy_origin}/stream?t={token}&sid={session_id}&u={}",
        percent_encode(resolved)
    )
}

pub fn rewrite_hls_playlist(
    playlist: &str,
    base_url: &Url,
    proxy_origin: &str,
    token: &str,
    session_id: u64,
) -> String {
    let mut out = String::with_capacity(playlist.len() * 2);
    for raw_line in playlist.lines() {
        let line = raw_line.trim_end_matches('\r');
        let trimmed = line.trim();
        if trimmed.is_empty() {
            out.push('\n');
            continue;
        }
        if trimmed.starts_with('#') {
            if line.contains("URI=\"") {
                out.push_str(&rewrite_uri_attributes(
                    line,
                    base_url,
                    proxy_origin,
                    token,
                    session_id,
                ));
            } else {
                out.push_str(line);
            }
            out.push('\n');
            continue;
        }
        if let Ok(resolved) = base_url.join(trimmed) {
            out.push_str(&proxy_entry_url(
                proxy_origin,
                token,
                session_id,
                resolved.as_str(),
            ));
        } else {
            out.push_str(line);
        }
        out.push('\n');
    }
    out
}

fn rewrite_uri_attributes(
    line: &str,
    base_url: &Url,
    proxy_origin: &str,
    token: &str,
    session_id: u64,
) -> String {
    let mut result = String::with_capacity(line.len() * 2);
    let mut rest = line;
    while let Some(idx) = rest.find("URI=\"") {
        result.push_str(&rest[..idx + 5]);
        let after_open = &rest[idx + 5..];
        if let Some(close_idx) = after_open.find('"') {
            let uri_val = &after_open[..close_idx];
            if let Ok(resolved) = base_url.join(uri_val) {
                result.push_str(&proxy_entry_url(
                    proxy_origin,
                    token,
                    session_id,
                    resolved.as_str(),
                ));
            } else {
                result.push_str(uri_val);
            }
            result.push('"');
            rest = &after_open[close_idx + 1..];
        } else {
            result.push_str(after_open);
            rest = "";
            break;
        }
    }
    result.push_str(rest);
    result
}

async fn write_simple_response(
    socket: &mut TcpStream,
    status: &str,
    content_type: &str,
    body: &[u8],
) -> std::io::Result<()> {
    let header = format!(
        "HTTP/1.1 {status}\r\n\
         Content-Type: {content_type}\r\n\
         Content-Length: {}\r\n\
         Access-Control-Allow-Origin: *\r\n\
         Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n\
         Access-Control-Allow-Headers: *\r\n\
         Cache-Control: no-store\r\n\
         Connection: close\r\n\r\n",
        body.len()
    );
    socket.write_all(header.as_bytes()).await?;
    if !body.is_empty() {
        socket.write_all(body).await?;
    }
    socket.flush().await
}

fn extract_playlist_stream_url(body: &str, base_url: &Url) -> Option<Url> {
    for raw_line in body.lines() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with('#') || line.starts_with('[') {
            continue;
        }
        // PLS format: File1=https://...
        let candidate = if let Some((k, v)) = line.split_once('=') {
            if k.trim().to_ascii_lowercase().starts_with("file") {
                v.trim()
            } else {
                continue;
            }
        } else {
            line
        };
        if candidate.starts_with("http://") || candidate.starts_with("https://") {
            if let Ok(u) = Url::parse(candidate) {
                return Some(u);
            }
        } else if let Ok(u) = base_url.join(candidate) {
            if u.scheme() == "http" || u.scheme() == "https" {
                return Some(u);
            }
        }
    }
    None
}

async fn fetch_upstream_with_retry(
    client: &reqwest::Client,
    target_url: &Url,
) -> Result<reqwest::Response, String> {
    let browser_ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    let first = tokio::time::timeout(
        std::time::Duration::from_secs(12),
        client.get(target_url.clone()).send(),
    )
    .await;

    let mut resp = match first {
        Ok(Ok(r)) => r,
        Ok(Err(e)) => {
            // Brief retry once on transient TCP reset / TLS hiccup
            tokio::time::sleep(std::time::Duration::from_millis(350)).await;
            match tokio::time::timeout(
                std::time::Duration::from_secs(12),
                client.get(target_url.clone()).send(),
            )
            .await
            {
                Ok(Ok(r2)) => r2,
                Ok(Err(e2)) => return Err(format!("Upstream error: {e2}")),
                Err(_) => return Err(format!("Upstream timed out ({e})")),
            }
        }
        Err(_) => return Err("Upstream connection timed out".to_string()),
    };

    // Some broadcasters (e.g. SomaFM) return 403 to non-browser User-Agents; retry once with a standard UA.
    if resp.status() == reqwest::StatusCode::FORBIDDEN {
        if let Ok(Ok(r2)) = tokio::time::timeout(
            std::time::Duration::from_secs(12),
            client
                .get(target_url.clone())
                .header(reqwest::header::USER_AGENT, browser_ua)
                .send(),
        )
        .await
        {
            resp = r2;
        }
    } else if resp.status().is_server_error() {
        tokio::time::sleep(std::time::Duration::from_millis(350)).await;
        if let Ok(Ok(r2)) = tokio::time::timeout(
            std::time::Duration::from_secs(12),
            client.get(target_url.clone()).send(),
        )
        .await
        {
            resp = r2;
        }
    }

    Ok(resp)
}

async fn handle_connection(
    mut socket: TcpStream,
    client: reqwest::Client,
    expected_token: String,
    proxy_origin: String,
    telemetry: Arc<ProxyTelemetry>,
) -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    let mut req_buf = Vec::with_capacity(2048);
    let mut tmp = [0u8; 1024];
    loop {
        let n = socket.read(&mut tmp).await?;
        if n == 0 {
            return Ok(());
        }
        req_buf.extend_from_slice(&tmp[..n]);
        if req_buf.windows(4).any(|w| w == b"\r\n\r\n") || req_buf.len() >= 16_384 {
            break;
        }
    }

    let req_text = String::from_utf8_lossy(&req_buf);
    let mut lines = req_text.lines();
    let request_line = lines.next().unwrap_or("");
    let mut parts = request_line.split_whitespace();
    let method = parts.next().unwrap_or("");
    let target = parts.next().unwrap_or("");

    if method.eq_ignore_ascii_case("OPTIONS") {
        write_simple_response(&mut socket, "204 No Content", "text/plain", b"").await?;
        return Ok(());
    }
    if !method.eq_ignore_ascii_case("GET") && !method.eq_ignore_ascii_case("HEAD") {
        write_simple_response(&mut socket, "405 Method Not Allowed", "text/plain", b"Method Not Allowed").await?;
        return Ok(());
    }

    let (path, query) = target.split_once('?').unwrap_or((target, ""));
    if path != "/stream" {
        write_simple_response(&mut socket, "404 Not Found", "text/plain", b"Not Found").await?;
        return Ok(());
    }

    let params = parse_query(query);
    if params.get("t").map(|s| s.as_str()) != Some(expected_token.as_str()) {
        write_simple_response(&mut socket, "403 Forbidden", "text/plain", b"Forbidden").await?;
        return Ok(());
    }

    let session_id: u64 = params
        .get("sid")
        .and_then(|s| s.parse().ok())
        .unwrap_or(0);
    let Some(raw_url) = params.get("u") else {
        write_simple_response(&mut socket, "400 Bad Request", "text/plain", b"Missing url").await?;
        return Ok(());
    };
    let Ok(parsed_url) = Url::parse(raw_url) else {
        write_simple_response(&mut socket, "400 Bad Request", "text/plain", b"Invalid url").await?;
        return Ok(());
    };
    if parsed_url.scheme() != "http" && parsed_url.scheme() != "https" {
        write_simple_response(&mut socket, "400 Bad Request", "text/plain", b"Unsupported scheme").await?;
        return Ok(());
    }

    // Never forward WebView2 `Range: bytes=0-` to infinite live radio servers (many Icecast/Shoutcast hosts reject or stall on Range).
    let mut resp = match fetch_upstream_with_retry(&client, &parsed_url).await {
        Ok(r) => r,
        Err(msg) => {
            write_simple_response(&mut socket, "502 Bad Gateway", "text/plain", msg.as_bytes()).await?;
            return Ok(());
        }
    };

    // Unwrap legacy .pls / plain .m3u playlist pointers (common on Radio Browser Discover feeds)
    let mut status = resp.status();
    if status.is_success() {
        let ct_low = resp
            .headers()
            .get(reqwest::header::CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("")
            .to_ascii_lowercase();
        let path_low = resp.url().path().to_ascii_lowercase();
        let is_pls_or_m3u = ct_low.contains("scpls")
            || path_low.ends_with(".pls")
            || (path_low.ends_with(".m3u") && !path_low.ends_with(".m3u8"));
        if is_pls_or_m3u {
            let base = resp.url().clone();
            let body = resp.text().await.unwrap_or_default();
            let Some(inner_url) = extract_playlist_stream_url(&body, &base) else {
                write_simple_response(&mut socket, "502 Bad Gateway", "text/plain", b"Empty playlist").await?;
                return Ok(());
            };
            resp = match fetch_upstream_with_retry(&client, &inner_url).await {
                Ok(r_inner) => r_inner,
                Err(msg) => {
                    write_simple_response(&mut socket, "502 Bad Gateway", "text/plain", msg.as_bytes()).await?;
                    return Ok(());
                }
            };
            status = resp.status();
        }
    }

    if !status.is_success() {
        let status_str = format!(
            "{} {}",
            status.as_u16(),
            status.canonical_reason().unwrap_or("Upstream Error")
        );
        write_simple_response(&mut socket, &status_str, "text/plain", b"").await?;
        return Ok(());
    }

    let final_url = resp.url().clone();
    let raw_ct = resp
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("audio/aac");
    let content_type = normalize_content_type(raw_ct, &final_url);

    if let Some(br) = parse_icy_bitrate(resp.headers()) {
        telemetry.set_kbps(session_id, br);
    }

    if method.eq_ignore_ascii_case("HEAD") {
        write_simple_response(&mut socket, "200 OK", &content_type, b"").await?;
        return Ok(());
    }

    if is_hls_content(&content_type, &final_url) {
        let text = resp.text().await?;
        let rewritten = rewrite_hls_playlist(
            &text,
            &final_url,
            &proxy_origin,
            &expected_token,
            session_id,
        );
        write_simple_response(
            &mut socket,
            "200 OK",
            "application/vnd.apple.mpegurl; charset=utf-8",
            rewritten.as_bytes(),
        )
        .await?;
        return Ok(());
    }

    let status_line = if status.as_u16() == 206 {
        "206 Partial Content"
    } else {
        "200 OK"
    };
    let mut header = format!(
        "HTTP/1.1 {status_line}\r\n\
         Content-Type: {content_type}\r\n\
         Access-Control-Allow-Origin: *\r\n\
         Cache-Control: no-store\r\n"
    );
    if let Some(cr) = resp
        .headers()
        .get(reqwest::header::CONTENT_RANGE)
        .and_then(|v| v.to_str().ok())
    {
        header.push_str(&format!("Content-Range: {cr}\r\n"));
    }
    header.push_str("Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n");
    socket.write_all(header.as_bytes()).await?;

    let mut stream = resp.bytes_stream();
    while let Some(chunk_res) = stream.next().await {
        if session_id > 0 && !telemetry.is_active(session_id) {
            break;
        }
        let Ok(chunk) = chunk_res else {
            break;
        };
        if chunk.is_empty() {
            continue;
        }
        telemetry.add_bytes(session_id, chunk.len() as u64);
        let size_line = format!("{:X}\r\n", chunk.len());
        if socket.write_all(size_line.as_bytes()).await.is_err() {
            break;
        }
        if socket.write_all(&chunk).await.is_err() {
            break;
        }
        if socket.write_all(b"\r\n").await.is_err() {
            break;
        }
    }
    let _ = socket.write_all(b"0\r\n\r\n").await;
    let _ = socket.flush().await;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rewrites_hls_segments_and_uri_attributes() {
        let playlist = "\
#EXTM3U
#EXT-X-VERSION:3
#EXT-X-KEY:METHOD=AES-128,URI=\"keys/key.bin\"
#EXT-X-MAP:URI=\"init.mp4\"
#EXTINF:6.0,
seg001.aac
#EXTINF:6.0,
https://cdn.example.com/live/seg002.aac?token=abc
";
        let base = Url::parse("https://radio.example.com/hls/master/index.m3u8").unwrap();
        let rewritten = rewrite_hls_playlist(playlist, &base, "http://127.0.0.1:42000", "tok", 7);

        assert!(rewritten.contains("URI=\"http://127.0.0.1:42000/stream?t=tok&sid=7&u=https%3A%2F%2Fradio.example.com%2Fhls%2Fmaster%2Fkeys%2Fkey.bin\""));
        assert!(rewritten.contains("URI=\"http://127.0.0.1:42000/stream?t=tok&sid=7&u=https%3A%2F%2Fradio.example.com%2Fhls%2Fmaster%2Finit.mp4\""));
        assert!(rewritten.contains("http://127.0.0.1:42000/stream?t=tok&sid=7&u=https%3A%2F%2Fradio.example.com%2Fhls%2Fmaster%2Fseg001.aac"));
        assert!(rewritten.contains("http://127.0.0.1:42000/stream?t=tok&sid=7&u=https%3A%2F%2Fcdn.example.com%2Flive%2Fseg002.aac%3Ftoken%3Dabc"));
    }

    #[test]
    fn percent_roundtrip_preserves_query_strings() {
        let orig = "https://stream.revma.ihrhls.com/zc185/hls.m3u8?a=1&b=hello+world";
        let enc = percent_encode(orig);
        assert_eq!(percent_decode(&enc), orig);
    }

    #[test]
    fn extracts_stream_url_from_pls_and_m3u_playlists() {
        let base = Url::parse("https://radio.example.com/listen.pls").unwrap();
        let pls = "[playlist]\nNumberOfEntries=1\nFile1=https://ice.example.com/stream.mp3\nTitle1=Test\n";
        assert_eq!(
            extract_playlist_stream_url(pls, &base).unwrap().as_str(),
            "https://ice.example.com/stream.mp3"
        );
        let m3u = "#EXTM3U\n#EXTINF:-1,Test\nhttps://cdn.example.com/live.aac\n";
        assert_eq!(
            extract_playlist_stream_url(m3u, &base).unwrap().as_str(),
            "https://cdn.example.com/live.aac"
        );
    }
}
