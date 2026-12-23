mod artwork;
mod icy_watcher;
mod stations;
mod stream_proxy;
mod updater;

use artwork::{fetch_artwork_url, ArtworkCache};
use icy_watcher::{clean_now_playing, run_icy_watcher, WatcherControl};
use serde::Serialize;
use std::sync::{Arc, Mutex};
#[cfg(not(target_os = "macos"))]
use tauri::tray::{MouseButton, MouseButtonState, TrayIconEvent};
use tauri::{
    menu::{Menu, MenuItem, PredefinedMenuItem, Submenu},
    tray::TrayIconBuilder,
    AppHandle, Emitter, Manager, PhysicalPosition, State, WindowEvent,
};
use tokio::sync::Mutex as AsyncMutex;

use stations::{
    load_all_stations, load_custom_stations, load_favorites, load_settings,
    run_post_update_cleanup_if_needed, save_custom_stations, save_favorites, save_settings,
    search_radio_browser, Station, UserSettings,
};
use stream_proxy::StreamProxy;
use updater::{check_for_update, download_and_install_update, InstallOutcome, UpdateInfo};

#[derive(Debug, Clone, Serialize)]
pub struct PlayerSnapshot {
    pub status: String, // "stopped" | "buffering" | "playing" | "paused"
    pub station: Option<Station>,
    pub now_playing: Option<String>,
    pub artwork_url: Option<String>,
    pub error: Option<String>,
    pub volume: i32,
    pub muted: bool,
    pub stream_kbs: Option<f32>,
    pub stream_kbps: Option<u32>,
    pub read_bytes: u64,
    pub leveler_db: Option<f32>,
}

#[derive(Debug, Clone, Serialize)]
pub struct BootstrapPayload {
    pub app_version: String,
    pub stations: Vec<Station>,
    pub favorites: Vec<String>,
    pub settings: UserSettings,
    pub player: PlayerSnapshot,
}

#[derive(Debug, Clone, Serialize)]
#[serde(tag = "cmd", rename_all = "snake_case")]
enum AudioCommand {
    Play {
        session_id: u64,
        proxy_url: String,
        is_hls: bool,
        volume: i32,
        muted: bool,
        auto_level: bool,
    },
    Pause {
        session_id: u64,
    },
    Resume {
        session_id: u64,
        proxy_url: String,
        is_hls: bool,
        volume: i32,
        muted: bool,
        auto_level: bool,
    },
    Stop,
    Volume {
        volume: i32,
        muted: bool,
    },
    AutoLevel {
        enabled: bool,
    },
}

struct InnerState {
    hydrated: bool,
    stations: Vec<Station>,
    favorites: Vec<String>,
    settings: UserSettings,
    current_station: Option<Station>,
    status: String,
    now_playing: Option<String>,
    artwork_url: Option<String>,
    error: Option<String>,
    stream_kbs: Option<f32>,
    stream_kbps: Option<u32>,
    read_bytes: u64,
    leveler_db: Option<f32>,
    session_id: u64,
    healed_station_id: Option<String>,
    active_queue_ids: Vec<String>,
    widget_positioned: bool,
    widget_save_seq: u64,
}

pub struct AppState {
    inner: Mutex<InnerState>,
    proxy: StreamProxy,
    watcher: Arc<AsyncMutex<WatcherControl>>,
    artwork_cache: Arc<ArtworkCache>,
}

impl AppState {
    fn snapshot(&self) -> PlayerSnapshot {
        let guard = self.inner.lock().unwrap();
        PlayerSnapshot {
            status: guard.status.clone(),
            station: guard.current_station.clone(),
            now_playing: guard.now_playing.clone(),
            artwork_url: guard.artwork_url.clone(),
            error: guard.error.clone(),
            volume: guard.settings.volume,
            muted: guard.settings.muted,
            stream_kbs: guard.stream_kbs,
            stream_kbps: guard.stream_kbps,
            read_bytes: guard.read_bytes,
            leveler_db: if guard.settings.auto_level {
                guard.leveler_db
            } else {
                None
            },
        }
    }
}

fn is_hls_url(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    lower.contains(".m3u8") || lower.contains("/hls/")
}

fn emit_audio_cmd(app: &AppHandle, cmd: AudioCommand) {
    let _ = app.emit_to("main", "audio-cmd", &cmd);
}

fn emit_player_state(app: &AppHandle, state: &AppState) {
    let snap = state.snapshot();
    let _ = app.emit("player-state", &snap);
    if let Some(tray) = app.tray_by_id("main-tray") {
        let tip = match (&snap.station, &snap.now_playing) {
            (Some(st), Some(np)) => format!("Pureband — {} • {}", st.name, np),
            (Some(st), None) => format!("Pureband — {} ({})", st.name, st.location),
            _ => "Pureband".to_string(),
        };
        let _ = tray.set_tooltip(Some(&tip));
    }
}

fn spawn_artwork_lookup(app: AppHandle, session_id: u64, track: String) {
    tauri::async_runtime::spawn(async move {
        let cache = {
            let st = app.state::<AppState>();
            st.artwork_cache.clone()
        };
        let url = fetch_artwork_url(&track, &cache).await;
        let st = app.state::<AppState>();
        let changed = {
            let mut guard = st.inner.lock().unwrap();
            if guard.session_id == session_id
                && guard.now_playing.as_deref() == Some(track.as_str())
                && guard.artwork_url != url
            {
                guard.artwork_url = url;
                true
            } else {
                false
            }
        };
        if changed {
            emit_player_state(&app, &st);
        }
    });
}

async fn start_station_playback(
    app: &AppHandle,
    state: &AppState,
    station: Station,
) -> Result<PlayerSnapshot, String> {
    let (volume, muted, auto_level, session_id) = {
        let mut w = state.watcher.lock().await;
        let sid = w.cancel();

        let mut guard = state.inner.lock().unwrap();
        guard.current_station = Some(station.clone());
        guard.status = "buffering".to_string();
        guard.now_playing = None;
        guard.artwork_url = None;
        guard.error = None;
        guard.stream_kbs = None;
        guard.stream_kbps = None;
        guard.read_bytes = 0;
        guard.leveler_db = if guard.settings.auto_level { Some(0.0) } else { None };
        guard.session_id = sid;
        if guard.healed_station_id.as_deref() != Some(station.id.as_str()) {
            guard.healed_station_id = None;
        }
        guard.settings.last_station_id = Some(station.id.clone());
        save_settings(app, &guard.settings);
        (
            guard.settings.volume,
            guard.settings.muted,
            guard.settings.auto_level,
            sid,
        )
    };

    state.proxy.telemetry.reset_session(session_id);
    let proxy_url = state.proxy.build_url(session_id, &station.url);
    let is_hls = is_hls_url(&station.url);

    emit_audio_cmd(
        app,
        AudioCommand::Play {
            session_id,
            proxy_url,
            is_hls,
            volume,
            muted,
            auto_level,
        },
    );

    let app_clone = app.clone();
    let watcher_ctrl = state.watcher.clone();
    let url = station.url.clone();

    let handle = tauri::async_runtime::spawn(async move {
        run_icy_watcher(url, session_id, watcher_ctrl, move |sid, track| {
            let st = app_clone.state::<AppState>();
            let changed = {
                let mut guard = st.inner.lock().unwrap();
                if guard.session_id == sid && guard.now_playing != track {
                    guard.now_playing = track.clone();
                    guard.artwork_url = None;
                    true
                } else {
                    false
                }
            };
            if changed {
                emit_player_state(&app_clone, &st);
                if let Some(t) = track {
                    spawn_artwork_lookup(app_clone.clone(), sid, t);
                }
            }
        })
        .await;
    });

    {
        let mut w = state.watcher.lock().await;
        if w.session_id() == session_id {
            w.set_handle(handle);
        } else {
            handle.abort();
        }
    }

    emit_player_state(app, state);
    Ok(state.snapshot())
}

fn show_main_window_internal(app: &AppHandle) {
    if let Some(main_win) = app.get_webview_window("main") {
        let _ = main_win.unminimize();
        let _ = main_win.show();
        let _ = main_win.set_focus();
    }
}

#[cfg(target_os = "windows")]
fn apply_dark_titlebar(window: &tauri::WebviewWindow) {
    use std::ffi::c_void;
    #[link(name = "dwmapi")]
    extern "system" {
        fn DwmSetWindowAttribute(
            hwnd: *mut c_void,
            dw_attribute: u32,
            pv_attribute: *const c_void,
            cb_attribute: u32,
        ) -> i32;
    }

    if let Ok(hwnd) = window.hwnd() {
        let raw_hwnd = hwnd.0 as *mut c_void;
        let dark_mode: i32 = 1;
        // COLORREF is 0x00BBGGRR: #13151A -> 0x001A1513, #F8FAFC -> 0x00FCFAF8
        let caption_color: u32 = 0x001A_1513;
        let text_color: u32 = 0x00FC_FAF8;
        unsafe {
            // DWMWA_USE_IMMERSIVE_DARK_MODE (20)
            let _ = DwmSetWindowAttribute(
                raw_hwnd,
                20,
                &dark_mode as *const _ as *const c_void,
                std::mem::size_of::<i32>() as u32,
            );
            // DWMWA_CAPTION_COLOR (35) — Windows 11+
            let _ = DwmSetWindowAttribute(
                raw_hwnd,
                35,
                &caption_color as *const _ as *const c_void,
                std::mem::size_of::<u32>() as u32,
            );
            // DWMWA_TEXT_COLOR (36) — Windows 11+
            let _ = DwmSetWindowAttribute(
                raw_hwnd,
                36,
                &text_color as *const _ as *const c_void,
                std::mem::size_of::<u32>() as u32,
            );
        }
    }
}

fn rect_visible_in_work_area(
    x: i32,
    y: i32,
    w: i32,
    h: i32,
    work_x: i32,
    work_y: i32,
    work_w: i32,
    work_h: i32,
) -> bool {
    let min_visible = 48_i32;
    let overlap_x = (x + w).min(work_x + work_w) - x.max(work_x);
    let overlap_y = (y + h).min(work_y + work_h) - y.max(work_y);
    overlap_x >= min_visible && overlap_y >= min_visible
}

fn default_widget_position(widget: &tauri::WebviewWindow) -> Option<PhysicalPosition<i32>> {
    let monitor = widget.primary_monitor().ok().flatten()?;
    let work = monitor.work_area();
    let w_size = widget
        .outer_size()
        .unwrap_or(tauri::PhysicalSize::new(456, 128));
    let margin = (20.0 * monitor.scale_factor()).round() as i32;
    let x = work.position.x + work.size.width as i32 - w_size.width as i32 - margin;
    let y = if cfg!(target_os = "macos") {
        // macOS: top-right below the menu bar, clear of the bottom Dock
        work.position.y + margin
    } else {
        // Windows / Linux: bottom-right above the taskbar
        work.position.y + work.size.height as i32 - w_size.height as i32 - margin
    };
    Some(PhysicalPosition::new(
        x.max(work.position.x),
        y.max(work.position.y),
    ))
}

fn is_saved_widget_pos_visible(widget: &tauri::WebviewWindow, x: i32, y: i32) -> bool {
    let w_size = widget
        .outer_size()
        .unwrap_or(tauri::PhysicalSize::new(456, 128));
    let Ok(monitors) = widget.available_monitors() else {
        return false;
    };
    monitors.iter().any(|m| {
        let work = m.work_area();
        rect_visible_in_work_area(
            x,
            y,
            w_size.width as i32,
            w_size.height as i32,
            work.position.x,
            work.position.y,
            work.size.width as i32,
            work.size.height as i32,
        )
    })
}

fn show_widget_internal(app: &AppHandle, state: &AppState) {
    if let Some(widget) = app.get_webview_window("widget") {
        let (need_pos, saved_pos) = {
            let mut guard = state.inner.lock().unwrap();
            let saved = guard.settings.widget_x.zip(guard.settings.widget_y);
            if !guard.widget_positioned {
                guard.widget_positioned = true;
                (true, saved)
            } else {
                (false, saved)
            }
        };
        if need_pos {
            let target = saved_pos
                .filter(|&(x, y)| is_saved_widget_pos_visible(&widget, x, y))
                .map(|(x, y)| PhysicalPosition::new(x, y))
                .or_else(|| default_widget_position(&widget));
            if let Some(pos) = target {
                let _ = widget.set_position(pos);
            }
        }
        let _ = widget.show();
    }
}

fn reset_widget_position_internal(app: &AppHandle, state: &AppState) {
    {
        let mut guard = state.inner.lock().unwrap();
        guard.settings.widget_x = None;
        guard.settings.widget_y = None;
        guard.widget_positioned = true;
        save_settings(app, &guard.settings);
    }
    if let Some(widget) = app.get_webview_window("widget") {
        if let Some(pos) = default_widget_position(&widget) {
            let _ = widget.set_position(pos);
        }
        let _ = widget.show();
    }
}

fn ensure_hydrated(app: &AppHandle, state: &AppState) -> Vec<Station> {
    let mut guard = state.inner.lock().unwrap();
    if !guard.hydrated {
        let mut settings = load_settings(app);
        let mut favorites = load_favorites(app);
        run_post_update_cleanup_if_needed(app, &mut settings, &mut favorites);
        guard.stations = load_all_stations(app);
        guard.favorites = favorites;
        guard.settings = settings;
        guard.hydrated = true;
    }
    guard.stations.clone()
}

#[tauri::command]
fn get_bootstrap(app: AppHandle, state: State<'_, AppState>) -> BootstrapPayload {
    ensure_hydrated(&app, &state);
    let player = state.snapshot();
    let guard = state.inner.lock().unwrap();
    BootstrapPayload {
        app_version: env!("CARGO_PKG_VERSION").to_string(),
        stations: guard.stations.clone(),
        favorites: guard.favorites.clone(),
        settings: guard.settings.clone(),
        player,
    }
}

#[tauri::command]
async fn play_station(
    app: AppHandle,
    state: State<'_, AppState>,
    station_id: String,
) -> Result<PlayerSnapshot, String> {
    let station = {
        let guard = state.inner.lock().unwrap();
        guard
            .stations
            .iter()
            .find(|s| s.id == station_id)
            .cloned()
            .ok_or_else(|| format!("Station not found: {station_id}"))?
    };
    start_station_playback(&app, &state, station).await
}

#[tauri::command]
async fn play_external_station(
    app: AppHandle,
    state: State<'_, AppState>,
    station: Station,
) -> Result<PlayerSnapshot, String> {
    start_station_playback(&app, &state, station).await
}

#[tauri::command]
async fn toggle_play_pause(
    app: AppHandle,
    state: State<'_, AppState>,
) -> Result<PlayerSnapshot, String> {
    let (status, station, last_id, sid, volume, muted, auto_level) = {
        let guard = state.inner.lock().unwrap();
        (
            guard.status.clone(),
            guard.current_station.clone(),
            guard.settings.last_station_id.clone(),
            guard.session_id,
            guard.settings.volume,
            guard.settings.muted,
            guard.settings.auto_level,
        )
    };

    match status.as_str() {
        "playing" | "buffering" => {
            emit_audio_cmd(&app, AudioCommand::Pause { session_id: sid });
            {
                let mut guard = state.inner.lock().unwrap();
                guard.status = "paused".to_string();
                guard.stream_kbs = None;
                guard.leveler_db = None;
            }
            emit_player_state(&app, &state);
            Ok(state.snapshot())
        }
        "paused" => {
            if let Some(st) = station {
                let next_sid = {
                    let mut guard = state.inner.lock().unwrap();
                    guard.session_id += 1;
                    guard.status = "buffering".to_string();
                    guard.error = None;
                    guard.stream_kbs = None;
                    guard.session_id
                };
                state.proxy.telemetry.reset_session(next_sid);
                let proxy_url = state.proxy.build_url(next_sid, &st.url);
                emit_audio_cmd(
                    &app,
                    AudioCommand::Resume {
                        session_id: next_sid,
                        proxy_url,
                        is_hls: is_hls_url(&st.url),
                        volume,
                        muted,
                        auto_level,
                    },
                );
                emit_player_state(&app, &state);
                Ok(state.snapshot())
            } else {
                Ok(state.snapshot())
            }
        }
        _ => {
            if let Some(st) = station {
                start_station_playback(&app, &state, st).await
            } else if let Some(id) = last_id {
                let maybe = {
                    let guard = state.inner.lock().unwrap();
                    guard.stations.iter().find(|s| s.id == id).cloned()
                };
                if let Some(st) = maybe {
                    start_station_playback(&app, &state, st).await
                } else {
                    Ok(state.snapshot())
                }
            } else {
                let first = {
                    let guard = state.inner.lock().unwrap();
                    guard.stations.first().cloned()
                };
                if let Some(st) = first {
                    start_station_playback(&app, &state, st).await
                } else {
                    Ok(state.snapshot())
                }
            }
        }
    }
}

#[tauri::command]
async fn stop_playback(app: AppHandle, state: State<'_, AppState>) -> Result<PlayerSnapshot, String> {
    let next_sid = {
        let mut w = state.watcher.lock().await;
        w.cancel()
    };
    state.proxy.telemetry.stop_session(next_sid);
    emit_audio_cmd(&app, AudioCommand::Stop);
    {
        let mut guard = state.inner.lock().unwrap();
        guard.status = "stopped".to_string();
        guard.now_playing = None;
        guard.artwork_url = None;
        guard.error = None;
        guard.stream_kbs = None;
        guard.stream_kbps = None;
        guard.read_bytes = 0;
        guard.leveler_db = None;
        guard.session_id = next_sid;
    }
    emit_player_state(&app, &state);
    Ok(state.snapshot())
}

#[tauri::command]
fn set_active_queue(state: State<'_, AppState>, station_ids: Vec<String>) {
    let mut guard = state.inner.lock().unwrap();
    guard.active_queue_ids = station_ids;
}

#[tauri::command]
async fn step_station(
    app: AppHandle,
    state: State<'_, AppState>,
    direction: i32,
) -> Result<PlayerSnapshot, String> {
    let next_st = {
        let guard = state.inner.lock().unwrap();
        let queue: Vec<Station> = if !guard.active_queue_ids.is_empty() {
            guard
                .active_queue_ids
                .iter()
                .filter_map(|id| guard.stations.iter().find(|s| &s.id == id).cloned())
                .collect()
        } else {
            guard.stations.clone()
        };
        let list = if queue.is_empty() {
            &guard.stations
        } else {
            &queue
        };
        if list.is_empty() {
            return Ok(state.snapshot());
        }
        let cur_idx = guard
            .current_station
            .as_ref()
            .and_then(|c| list.iter().position(|s| s.id == c.id));
        let len = list.len() as isize;
        let next_idx = match cur_idx {
            Some(idx) => ((idx as isize + if direction >= 0 { 1 } else { -1 }).rem_euclid(len)) as usize,
            None => if direction >= 0 { 0 } else { list.len() - 1 },
        };
        list[next_idx].clone()
    };
    start_station_playback(&app, &state, next_st).await
}

#[tauri::command]
fn set_volume(app: AppHandle, state: State<'_, AppState>, volume: i32) -> PlayerSnapshot {
    let v = volume.clamp(0, 100);
    let muted = {
        let mut guard = state.inner.lock().unwrap();
        guard.settings.volume = v;
        if v > 0 && guard.settings.muted {
            guard.settings.muted = false;
        }
        save_settings(&app, &guard.settings);
        guard.settings.muted
    };
    emit_audio_cmd(&app, AudioCommand::Volume { volume: v, muted });
    emit_player_state(&app, &state);
    state.snapshot()
}

#[tauri::command]
fn set_mute(app: AppHandle, state: State<'_, AppState>, muted: bool) -> PlayerSnapshot {
    let volume = {
        let mut guard = state.inner.lock().unwrap();
        guard.settings.muted = muted;
        save_settings(&app, &guard.settings);
        guard.settings.volume
    };
    emit_audio_cmd(&app, AudioCommand::Volume { volume, muted });
    emit_player_state(&app, &state);
    state.snapshot()
}

#[tauri::command]
fn report_audio_state(
    app: AppHandle,
    state: State<'_, AppState>,
    session_id: u64,
    status: String,
    error: Option<String>,
    bitrate_kbps: Option<u32>,
) {
    if let Some(br) = bitrate_kbps {
        state.proxy.telemetry.set_kbps(session_id, br);
    }
    let (changed, heal_target) = {
        let mut guard = state.inner.lock().unwrap();
        if guard.session_id != session_id {
            (false, None)
        } else {
            let mut updated = false;
            let mut to_heal: Option<Station> = None;
            if matches!(status.as_str(), "playing" | "buffering" | "paused" | "stopped")
                && guard.status != status
            {
                guard.status = status.clone();
                if status == "playing" {
                    guard.error = None;
                } else if status == "stopped" {
                    guard.stream_kbs = None;
                }
                updated = true;
            }
            if let Some(err_msg) = error {
                if guard.error.as_deref() != Some(err_msg.as_str()) {
                    guard.error = Some(err_msg);
                    updated = true;
                }
                // Auto-heal once per station if the stream fails: query Radio Browser for a fresh live URL.
                if let Some(cur) = guard.current_station.clone() {
                    if guard.healed_station_id.as_deref() != Some(cur.id.as_str()) {
                        guard.healed_station_id = Some(cur.id.clone());
                        guard.error = Some("Stream failed — checking Radio Browser for updated feed...".to_string());
                        updated = true;
                        to_heal = Some(cur);
                    }
                }
            }
            if let Some(br) = bitrate_kbps {
                if br > 0 && guard.stream_kbps != Some(br) {
                    guard.stream_kbps = Some(br);
                    updated = true;
                }
            }
            (updated, to_heal)
        }
    };
    if changed {
        emit_player_state(&app, &state);
    }
    if let Some(failed_station) = heal_target {
        let app_c = app.clone();
        tauri::async_runtime::spawn(async move {
            let replacement = stations::find_replacement_stream_url(&failed_station).await;
            let st = app_c.state::<AppState>();
            let still_same_session = {
                let guard = st.inner.lock().unwrap();
                guard.session_id == session_id
            };
            if !still_same_session {
                return;
            }
            if let Some(new_url) = replacement {
                let mut healed = failed_station;
                healed.url = new_url;
                let _ = start_station_playback(&app_c, &st, healed).await;
            } else {
                {
                    let mut guard = st.inner.lock().unwrap();
                    if guard.session_id == session_id {
                        guard.error = Some("Stream unavailable (no working fallback found on Radio Browser)".to_string());
                    }
                }
                emit_player_state(&app_c, &st);
            }
        });
    }
}

#[tauri::command]
fn report_leveler_gain(
    app: AppHandle,
    state: State<'_, AppState>,
    session_id: u64,
    leveler_db: Option<f32>,
) {
    let normalized = leveler_db
        .filter(|v| v.is_finite())
        .map(|v| (v * 10.0).round() / 10.0);
    let changed = {
        let mut guard = state.inner.lock().unwrap();
        if guard.session_id != session_id {
            false
        } else {
            let next = if guard.settings.auto_level {
                normalized
            } else {
                None
            };
            if guard.leveler_db != next {
                guard.leveler_db = next;
                true
            } else {
                false
            }
        }
    };
    if changed {
        emit_player_state(&app, &state);
    }
}

#[tauri::command]
fn report_now_playing(
    app: AppHandle,
    state: State<'_, AppState>,
    session_id: u64,
    raw_title: String,
) {
    let cleaned = clean_now_playing(&raw_title);
    let changed = {
        let mut guard = state.inner.lock().unwrap();
        if guard.session_id == session_id && cleaned.is_some() && guard.now_playing != cleaned {
            guard.now_playing = cleaned.clone();
            guard.artwork_url = None;
            true
        } else {
            false
        }
    };
    if changed {
        emit_player_state(&app, &state);
        if let Some(track) = cleaned {
            spawn_artwork_lookup(app, session_id, track);
        }
    }
}

#[tauri::command]
fn toggle_favorite(app: AppHandle, state: State<'_, AppState>, station_id: String) -> Vec<String> {
    let favs = {
        let mut guard = state.inner.lock().unwrap();
        if let Some(pos) = guard.favorites.iter().position(|id| id == &station_id) {
            guard.favorites.remove(pos);
        } else {
            guard.favorites.push(station_id);
        }
        save_favorites(&app, &guard.favorites);
        guard.favorites.clone()
    };
    let _ = app.emit("favorites-updated", &favs);
    favs
}

#[tauri::command]
fn add_custom_station(
    app: AppHandle,
    state: State<'_, AppState>,
    mut station: Station,
) -> Vec<Station> {
    // If the stream URL already exists in the library (curated or custom), favorite the existing station instead of duplicating.
    let norm_new = stations::normalize_stream_url(&station.url);
    let existing_id = {
        let guard = state.inner.lock().unwrap();
        guard
            .stations
            .iter()
            .find(|s| {
                s.id == station.id
                    || (!norm_new.is_empty() && stations::normalize_stream_url(&s.url) == norm_new)
            })
            .map(|s| s.id.clone())
    };
    if let Some(matched_id) = existing_id {
        let (all, favs_updated) = {
            let mut guard = state.inner.lock().unwrap();
            let favs = if !guard.favorites.iter().any(|id| id == &matched_id) {
                guard.favorites.push(matched_id);
                save_favorites(&app, &guard.favorites);
                Some(guard.favorites.clone())
            } else {
                None
            };
            (guard.stations.clone(), favs)
        };
        if let Some(favs) = favs_updated {
            let _ = app.emit("favorites-updated", &favs);
        }
        return all;
    }

    station.custom = true;
    let added_id = station.id.clone();
    let mut custom = load_custom_stations(&app);
    if let Some(existing) = custom.iter_mut().find(|s| s.id == station.id) {
        *existing = station;
    } else {
        custom.push(station);
    }
    save_custom_stations(&app, &custom);

    let all = load_all_stations(&app);
    let favs_updated = {
        let mut guard = state.inner.lock().unwrap();
        guard.stations = all.clone();
        if !guard.favorites.iter().any(|id| id == &added_id) {
            guard.favorites.push(added_id);
            save_favorites(&app, &guard.favorites);
            Some(guard.favorites.clone())
        } else {
            None
        }
    };
    let _ = app.emit("stations-updated", &all);
    if let Some(favs) = favs_updated {
        let _ = app.emit("favorites-updated", &favs);
    }
    all
}

#[tauri::command]
fn remove_custom_station(
    app: AppHandle,
    state: State<'_, AppState>,
    station_id: String,
) -> Vec<Station> {
    let mut custom = load_custom_stations(&app);
    custom.retain(|s| s.id != station_id);
    save_custom_stations(&app, &custom);

    let all = load_all_stations(&app);
    let favs_updated = {
        let mut guard = state.inner.lock().unwrap();
        guard.stations = all.clone();
        let before = guard.favorites.len();
        guard.favorites.retain(|id| id != &station_id);
        if guard.favorites.len() != before {
            save_favorites(&app, &guard.favorites);
            Some(guard.favorites.clone())
        } else {
            None
        }
    };
    let _ = app.emit("stations-updated", &all);
    if let Some(favs) = favs_updated {
        let _ = app.emit("favorites-updated", &favs);
    }
    all
}

#[tauri::command]
fn update_settings(
    app: AppHandle,
    state: State<'_, AppState>,
    widget_on_minimize: Option<bool>,
    auto_level: Option<bool>,
) -> UserSettings {
    let mut emit_level: Option<bool> = None;
    let updated = {
        let mut guard = state.inner.lock().unwrap();
        if let Some(w) = widget_on_minimize {
            guard.settings.widget_on_minimize = w;
        }
        if let Some(al) = auto_level {
            guard.settings.auto_level = al;
            if !al {
                guard.leveler_db = None;
            }
            emit_level = Some(al);
        }
        save_settings(&app, &guard.settings);
        guard.settings.clone()
    };
    if let Some(enabled) = emit_level {
        emit_audio_cmd(&app, AudioCommand::AutoLevel { enabled });
        emit_player_state(&app, &state);
    }
    updated
}

#[tauri::command]
fn show_widget(app: AppHandle, state: State<'_, AppState>) {
    show_widget_internal(&app, &state);
}

#[tauri::command]
fn hide_widget(app: AppHandle) {
    if let Some(w) = app.get_webview_window("widget") {
        let _ = w.hide();
    }
}

#[tauri::command]
fn show_main_window(app: AppHandle) {
    show_main_window_internal(&app);
}

#[tauri::command]
async fn search_world_stations(
    query: Option<String>,
    country: Option<String>,
) -> Result<Vec<Station>, String> {
    search_radio_browser(query, country).await
}

#[tauri::command]
fn open_external_url(url: String) -> Result<(), String> {
    let parsed = url::Url::parse(url.trim()).map_err(|_| "Invalid URL".to_string())?;
    let host = parsed.host_str().unwrap_or("").to_ascii_lowercase();
    let allowed = parsed.scheme() == "https"
        && (host == "chualabs.com"
            || host.ends_with(".chualabs.com")
            || host == "github.com");
    if !allowed {
        return Err("URL host is not allowed".to_string());
    }
    let clean = parsed.as_str();
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        std::process::Command::new("cmd.exe")
            .args(["/C", "start", "", clean])
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .map_err(|e| format!("Failed to open link: {e}"))?;
    }
    #[cfg(target_os = "macos")]
    {
        std::process::Command::new("open")
            .arg(clean)
            .spawn()
            .map_err(|e| format!("Failed to open link: {e}"))?;
    }
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        std::process::Command::new("xdg-open")
            .arg(clean)
            .spawn()
            .map_err(|e| format!("Failed to open link: {e}"))?;
    }
    Ok(())
}

#[tauri::command]
async fn check_app_update() -> Result<UpdateInfo, String> {
    check_for_update().await
}

#[tauri::command]
async fn install_app_update(
    app: AppHandle,
    download_url: String,
    asset_name: String,
    sha256_url: Option<String>,
) -> Result<InstallOutcome, String> {
    let outcome = download_and_install_update(&app, download_url, asset_name, sha256_url).await?;
    if outcome.restarted {
        emit_audio_cmd(&app, AudioCommand::Stop);
        let app_c = app.clone();
        tauri::async_runtime::spawn(async move {
            tokio::time::sleep(std::time::Duration::from_millis(250)).await;
            app_c.exit(0);
        });
    }
    Ok(outcome)
}

fn setup_tray(app: &AppHandle, stations: &[Station]) -> tauri::Result<()> {
    let show_item = MenuItem::with_id(app, "show_main", "Open Pureband", true, None::<&str>)?;
    let widget_item =
        MenuItem::with_id(app, "toggle_widget", "Toggle Now Playing Widget", true, None::<&str>)?;
    let reset_widget_item =
        MenuItem::with_id(app, "reset_widget_pos", "Reset Widget Position", true, None::<&str>)?;
    let check_update_item =
        MenuItem::with_id(app, "check_updates", "Check for Updates...", true, None::<&str>)?;
    let play_pause_item =
        MenuItem::with_id(app, "play_pause", "Play / Pause", true, None::<&str>)?;
    let stop_item = MenuItem::with_id(app, "stop", "Stop", true, None::<&str>)?;

    let quick_sub = Submenu::new(app, "Quick Tune", true)?;
    for st in stations.iter().take(10) {
        let label = format!("{} ({})", st.name, st.location);
        let item = MenuItem::with_id(app, format!("quick:{}", st.id), label, true, None::<&str>)?;
        quick_sub.append(&item)?;
    }

    let quit_item = MenuItem::with_id(app, "quit", "Quit Pureband", true, None::<&str>)?;

    let menu = Menu::with_items(
        app,
        &[
            &show_item,
            &widget_item,
            &reset_widget_item,
            &check_update_item,
            &PredefinedMenuItem::separator(app)?,
            &play_pause_item,
            &stop_item,
            &quick_sub,
            &PredefinedMenuItem::separator(app)?,
            &quit_item,
        ],
    )?;

    let icon = app.default_window_icon().cloned();
    let mut builder = TrayIconBuilder::with_id("main-tray")
        .menu(&menu)
        .tooltip("Pureband")
        .show_menu_on_left_click(cfg!(target_os = "macos"))
        .on_menu_event(|app, event| {
            let id = event.id().as_ref().to_string();
            match id.as_str() {
                "show_main" => show_main_window_internal(app),
                "toggle_widget" => {
                    if let Some(w) = app.get_webview_window("widget") {
                        if w.is_visible().unwrap_or(false) {
                            let _ = w.hide();
                        } else {
                            let st = app.state::<AppState>();
                            show_widget_internal(app, &st);
                        }
                    }
                }
                "reset_widget_pos" => {
                    let st = app.state::<AppState>();
                    reset_widget_position_internal(app, &st);
                }
                "check_updates" => {
                    show_main_window_internal(app);
                    let _ = app.emit_to("main", "trigger-update-check", true);
                }
                "play_pause" => {
                    let app_c = app.clone();
                    tauri::async_runtime::spawn(async move {
                        let st = app_c.state::<AppState>();
                        let _ = toggle_play_pause(app_c.clone(), st).await;
                    });
                }
                "stop" => {
                    let app_c = app.clone();
                    tauri::async_runtime::spawn(async move {
                        let st = app_c.state::<AppState>();
                        let _ = stop_playback(app_c.clone(), st).await;
                    });
                }
                "quit" => {
                    emit_audio_cmd(app, AudioCommand::Stop);
                    app.exit(0);
                }
                other if other.starts_with("quick:") => {
                    let station_id = other.trim_start_matches("quick:").to_string();
                    let app_c = app.clone();
                    tauri::async_runtime::spawn(async move {
                        let st = app_c.state::<AppState>();
                        let _ = play_station(app_c.clone(), st, station_id).await;
                    });
                }
                _ => {}
            }
        })
        .on_tray_icon_event(|tray, event| {
            #[cfg(not(target_os = "macos"))]
            if let TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            } = event
            {
                let app = tray.app_handle();
                if let Some(main_win) = app.get_webview_window("main") {
                    if main_win.is_visible().unwrap_or(false)
                        && !main_win.is_minimized().unwrap_or(false)
                    {
                        let _ = main_win.hide();
                    } else {
                        show_main_window_internal(app);
                    }
                }
            }
            #[cfg(target_os = "macos")]
            let _ = (tray, event);
        });

    if let Some(ic) = icon {
        builder = builder.icon(ic);
    }
    builder.build(app)?;
    Ok(())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let (proxy, proxy_listener) =
        StreamProxy::bind().expect("failed to bind local stream proxy");
    let proxy_listener = Mutex::new(Some(proxy_listener));

    let initial_state = AppState {
        inner: Mutex::new(InnerState {
            hydrated: false,
            stations: Vec::new(),
            favorites: Vec::new(),
            settings: UserSettings::default(),
            current_station: None,
            status: "stopped".to_string(),
            now_playing: None,
            artwork_url: None,
            error: None,
            stream_kbs: None,
            stream_kbps: None,
            read_bytes: 0,
            leveler_db: None,
            session_id: 0,
            healed_station_id: None,
            active_queue_ids: Vec::new(),
            widget_positioned: false,
            widget_save_seq: 0,
        }),
        proxy,
        watcher: Arc::new(AsyncMutex::new(WatcherControl::default())),
        artwork_cache: Arc::new(ArtworkCache::default()),
    };

    tauri::Builder::default()
        .manage(initial_state)
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            show_main_window_internal(app);
        }))
        .setup(move |app| {
            let handle = app.handle();
            let st = handle.state::<AppState>();
            if let Some(listener) = proxy_listener.lock().unwrap().take() {
                st.proxy.spawn_server(listener);
            }
            let all_stations = ensure_hydrated(handle, &st);
            setup_tray(handle, &all_stations)?;

            #[cfg(target_os = "windows")]
            if let Some(main_win) = app.get_webview_window("main") {
                apply_dark_titlebar(&main_win);
            }

            // Poll local proxy throughput for live KB/s and bitrate telemetry
            let poll_app = handle.clone();
            tauri::async_runtime::spawn(async move {
                let mut interval = tokio::time::interval(std::time::Duration::from_millis(1500));
                let mut prev_bytes: u64 = 0;
                let mut prev_sid: u64 = 0;
                loop {
                    interval.tick().await;
                    let st = poll_app.state::<AppState>();
                    let (cur_status, cur_sid) = {
                        let guard = st.inner.lock().unwrap();
                        (guard.status.clone(), guard.session_id)
                    };
                    if cur_status == "stopped" || cur_status == "paused" {
                        prev_bytes = 0;
                        prev_sid = cur_sid;
                        continue;
                    }

                    let (read_bytes, proxy_kbps) = st.proxy.telemetry.snapshot(cur_sid);
                    let delta_kbs = if cur_sid == prev_sid && read_bytes >= prev_bytes {
                        let diff = read_bytes - prev_bytes;
                        if diff > 0 {
                            Some((((diff as f32 / 1.5) / 1000.0) * 10.0).round() / 10.0)
                        } else {
                            None
                        }
                    } else {
                        None
                    };
                    prev_bytes = read_bytes;
                    prev_sid = cur_sid;

                    let changed = {
                        let mut guard = st.inner.lock().unwrap();
                        if guard.session_id != cur_sid {
                            false
                        } else {
                            let next_kbps = proxy_kbps.or(guard.stream_kbps);
                            let next_kbs = delta_kbs.or(guard.stream_kbs);
                            if guard.stream_kbs != next_kbs
                                || guard.stream_kbps != next_kbps
                                || guard.read_bytes != read_bytes
                            {
                                guard.stream_kbs = next_kbs;
                                guard.stream_kbps = next_kbps;
                                guard.read_bytes = read_bytes;
                                true
                            } else {
                                false
                            }
                        }
                    };
                    if changed {
                        emit_player_state(&poll_app, &st);
                    }
                }
            });

            Ok(())
        })
        .on_window_event(|window, event| {
            let label = window.label().to_string();
            if label == "main" {
                match event {
                    WindowEvent::Resized(_) => {
                        if window.is_minimized().unwrap_or(false) {
                            let app = window.app_handle();
                            let st = app.state::<AppState>();
                            let show_w = {
                                let guard = st.inner.lock().unwrap();
                                guard.settings.widget_on_minimize
                            };
                            let _ = window.hide();
                            if show_w {
                                show_widget_internal(app, &st);
                            }
                        }
                    }
                    WindowEvent::CloseRequested { api, .. } => {
                        let app = window.app_handle();
                        let st = app.state::<AppState>();
                        let (is_active, show_w) = {
                            let guard = st.inner.lock().unwrap();
                            (guard.status != "stopped", guard.settings.widget_on_minimize)
                        };
                        if is_active {
                            api.prevent_close();
                            let _ = window.hide();
                            if show_w {
                                show_widget_internal(app, &st);
                            }
                        } else {
                            emit_audio_cmd(app, AudioCommand::Stop);
                            app.exit(0);
                        }
                    }
                    _ => {}
                }
            } else if label == "widget" {
                match event {
                    WindowEvent::Moved(pos) => {
                        if pos.x > -10_000
                            && pos.y > -10_000
                            && window.is_visible().unwrap_or(false)
                        {
                            let app = window.app_handle();
                            let st = app.state::<AppState>();
                            let seq_opt = {
                                let mut guard = st.inner.lock().unwrap();
                                if guard.widget_positioned
                                    && (guard.settings.widget_x != Some(pos.x)
                                        || guard.settings.widget_y != Some(pos.y))
                                {
                                    guard.settings.widget_x = Some(pos.x);
                                    guard.settings.widget_y = Some(pos.y);
                                    guard.widget_save_seq += 1;
                                    Some(guard.widget_save_seq)
                                } else {
                                    None
                                }
                            };
                            if let Some(seq) = seq_opt {
                                let app_c = app.clone();
                                tauri::async_runtime::spawn(async move {
                                    tokio::time::sleep(std::time::Duration::from_millis(350)).await;
                                    let st = app_c.state::<AppState>();
                                    let settings_to_save = {
                                        let guard = st.inner.lock().unwrap();
                                        if guard.widget_save_seq == seq {
                                            Some(guard.settings.clone())
                                        } else {
                                            None
                                        }
                                    };
                                    if let Some(s) = settings_to_save {
                                        save_settings(&app_c, &s);
                                    }
                                });
                            }
                        }
                    }
                    WindowEvent::CloseRequested { api, .. } => {
                        api.prevent_close();
                        let _ = window.hide();
                    }
                    _ => {}
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            get_bootstrap,
            play_station,
            play_external_station,
            toggle_play_pause,
            stop_playback,
            set_active_queue,
            step_station,
            set_volume,
            set_mute,
            report_audio_state,
            report_leveler_gain,
            report_now_playing,
            toggle_favorite,
            add_custom_station,
            remove_custom_station,
            update_settings,
            show_widget,
            hide_widget,
            show_main_window,
            search_world_stations,
            check_app_update,
            install_app_update,
            open_external_url,
        ])
        .build(tauri::generate_context!())
        .expect("error while building Pureband")
        .run(|app, event| {
            #[cfg(target_os = "macos")]
            if let tauri::RunEvent::Reopen { .. } = event {
                show_main_window_internal(app);
            }
            #[cfg(not(target_os = "macos"))]
            let _ = (app, event);
        });
}

#[cfg(test)]
mod tests {
    use super::rect_visible_in_work_area;
    use crate::stations::UserSettings;

    #[test]
    fn validates_widget_visibility_within_monitor_work_area() {
        // Primary 1920x1080 work area
        assert!(rect_visible_in_work_area(1444, 20, 456, 128, 0, 0, 1920, 1080));
        // Secondary display on the right (x = 1920..3840)
        assert!(rect_visible_in_work_area(2400, 100, 456, 128, 1920, 0, 1920, 1080));
        // Unplugged right monitor coordinate should fail visibility against primary only
        assert!(!rect_visible_in_work_area(2400, 100, 456, 128, 0, 0, 1920, 1080));
        // Barely peeking (<48px) off-screen should also fail
        assert!(!rect_visible_in_work_area(1900, 20, 456, 128, 0, 0, 1920, 1080));
    }

    #[test]
    fn user_settings_deserializes_without_widget_coords() {
        let raw = r#"{"volume":75,"muted":false,"widget_on_minimize":true,"last_station_id":"yes-933"}"#;
        let parsed: UserSettings = serde_json::from_str(raw).unwrap();
        assert_eq!(parsed.volume, 75);
        assert_eq!(parsed.widget_x, None);
        assert_eq!(parsed.widget_y, None);
        assert!(parsed.auto_level);
    }
}
