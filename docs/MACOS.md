# macOS Guide

**Pureband** ships as a native **Universal macOS app** (`Pureband-v0.14.1-macos-universal.dmg`) that runs natively at full speed on both **Apple Silicon (M1 / M2 / M3 / M4)** and **Intel Macs** running **macOS 11 Big Sur or later**. No VLC or external audio frameworks are required.

---

## Installation

1. Download **`Pureband-v0.14.1-macos-universal.dmg`** from [**GitHub Releases**](https://github.com/chuakaien/Pureband/releases/latest).
2. Double-click the `.dmg` and drag **Pureband.app** into your **Applications** folder.
3. Launch **Pureband** from Applications or Spotlight.

### First-Launch Gatekeeper Notice (Unsigned Build)

Because open-source community builds are ad-hoc signed rather than notarized with a paid Apple Developer ID certificate, macOS Gatekeeper may display *"Pureband can't be opened"* or *"Pureband is damaged"* on first launch (especially on macOS Sequoia 15+):

- **Option 1 — System Settings:** Try opening Pureband once, then go to **System Settings → Privacy & Security → Security** and click **Open Anyway**.
- **Option 2 — Terminal (one-time):** Clear the download quarantine flag:
  ```bash
  xattr -cr /Applications/Pureband.app
  ```

---

## macOS-Specific Features

| Feature | Behavior on macOS |
| --- | --- |
| **Universal Binary** | Single `.app` contains native `arm64` (Apple Silicon) and `x86_64` (Intel) slices. |
| **Built-In Audio Engine** | Uses macOS `WKWebView` + `hls.js` (with automatic native AVFoundation HLS fallback) backed by Pureband's localhost Rust stream proxy. Zero third-party dependencies. |
| **Auto Volume Leveler** | Real-time Web Audio loudness normalizer + soft safety limiter automatically balances quiet and loud radio streams to a consistent volume (ON by default; toggle via **Auto level** in the top bar). |
| **Floating Mini Widget** | Defaults to **top-right** (just below the macOS menu bar, clear of the bottom Dock) and automatically remembers wherever you drag it across launches. Use **Reset Widget Position** in the menu bar to snap it back anytime. |
| **Menu Bar Quick-Tune** | Left-click the Pureband icon in the macOS menu bar for **Open Pureband**, **Toggle Now Playing Widget**, **Reset Widget Position**, **Play / Pause**, **Stop**, **Quick Tune**, and **Quit Pureband**. |
| **Dock & Background Playback** | Closing the main window while a station is playing keeps audio streaming in the background (and opens the floating Mini Widget if *Widget on minimize* is enabled). Click the **Pureband icon in the Dock** anytime to bring the main window back. |
| **Now Playing & Media Keys** | Integrates with macOS **Now Playing** (Control Center) and keyboard **Play / Pause / Next / Previous** media keys with live album art. |
| **In-App Updates** | Checks GitHub Releases automatically (or anytime via the version button / menu bar **Check for Updates**), verifies `SHA256SUMS.txt`, and opens the downloaded `.dmg` directly without browser quarantine flags. |
| **Data Persistence** | Favorites, custom stations, and preferences are stored in `~/Library/Application Support/com.chuakaien.aether`. |
