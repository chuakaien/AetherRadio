<div align="center">

<img src="src-tauri/icons/128x128.png?v=0.12.0" alt="Pureband icon" width="88" height="88" />

# Pureband

**A sleek, lightweight internet radio player for Windows, macOS & Android — by [ChuaLabs](https://chualabs.com/).**

[![by ChuaLabs](https://img.shields.io/badge/by-ChuaLabs-18201a)](https://chualabs.com/)
[![CI](https://github.com/chuakaien/Pureband/actions/workflows/ci.yml/badge.svg)](https://github.com/chuakaien/Pureband/actions/workflows/ci.yml)
[![Latest Release](https://img.shields.io/github/v/release/chuakaien/Pureband?color=38bdf8&label=release)](https://github.com/chuakaien/Pureband/releases/latest)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Platforms](https://img.shields.io/badge/platforms-Android%20%7C%20Windows%20%7C%20macOS-1c1c1e)](#downloads)
[![Stations](https://img.shields.io/badge/catalog-108%20verified%20stations-30d158)](docs/STATIONS.md)

[Downloads](#downloads) · [Features](#features) · [Audio Quality Tiers](#audio-quality-tiers) · [Station Catalog](docs/STATIONS.md) · [macOS Guide](docs/MACOS.md) · [Android Car & Auto](docs/ANDROID_CAR.md) · [Building](docs/BUILDING.md) · [Contributing](CONTRIBUTING.md)

</div>

---

## Overview

**Pureband** brings a refined, distraction-free dark listening experience to both your desktop and your car dashboard—powered by a single, live-verified **108-station** global catalog ([`stations.json`](stations.json)) plus on-demand access to **45,000+ stations** via [Radio Browser](https://www.radio-browser.info/).

- **Android (`android/`):** Native **Kotlin + Jetpack Compose + Media3 ExoPlayer** app with adaptive layouts for phones, car head units, and Android Auto. Zero external dependencies required.
- **Desktop (`src/` + `src-tauri/`):** Fast, minimal **Rust + Tauri v2** desktop app for **Windows & macOS (Apple Silicon + Intel)** with built-in WebView + `hls.js` playback, a floating always-on-top mini widget, and menu bar / system tray quick-tune controls. Zero external dependencies required.

---

## Screenshots

### Desktop (Windows & macOS)

<p align="center">
  <img src="docs/screenshots/desktop-windows.png?v=0.12.0" alt="Pureband Desktop on Windows" width="760" />
</p>

### Android Car Split Dashboard (Landscape)

<p align="center">
  <img src="docs/screenshots/android-car-dashboard.png?v=0.12.0" alt="Pureband Android Car Split Dashboard" width="760" />
</p>

### Android Phone & 1/3 Car Split-Screen

<p align="center">
  <img src="docs/screenshots/android-now-playing.png?v=0.12.0" alt="Pureband Android Now Playing" width="270" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/screenshots/android-phone.png?v=0.12.0" alt="Pureband Android Station Browser" width="270" />
</p>

---

## Downloads

Grab the latest builds from [**GitHub Releases**](https://github.com/chuakaien/Pureband/releases/latest):

| Platform | Package | Requirements & Quick Install |
| --- | --- | --- |
| **Android** | `Pureband-v0.14.1-android.apk` | **Android 8.0+ (API 26+)**. Download the `.apk`, allow *Install unknown apps*, and tap to install. See the [Android Car & Auto Guide](docs/ANDROID_CAR.md) for head unit & Android Auto setup. |
| **Windows** *(Standalone x64)* | `Pureband-v0.14.1-windows-x64.exe` | **Windows 10/11 (64-bit)**. Single standalone executable—no installer, DLLs, or VLC required. Just download and run. |
| **macOS** *(Universal `.dmg`)* | `Pureband-v0.14.1-macos-universal.dmg` | **macOS 11+ (Apple Silicon & Intel)**. Drag `Pureband.app` into Applications—no VLC required. See first-launch note below. |

> **macOS First Launch (Unsigned Build):** If macOS says *"Apple could not verify Pureband.app"*, click **Done**, open **System Settings → Privacy & Security → Security**, and click **Open Anyway** (or run `xattr -cr /Applications/Pureband.app` once in Terminal). See [docs/MACOS.md](docs/MACOS.md) for details.

---

## Features

| Capability | Android | Windows & macOS |
| --- | --- | --- |
| **Curated Catalog** | 108 live-verified stations auto-synced from `stations.json` + **Top 40** tab (22 global CHR stations) | Identical 108-station catalog + **Top 40** tab + quality-tier sorting (`HD` / `High` / `Std` / `Low`) |
| **Global Discovery** | Search **45,000+ stations** via Radio Browser with country filters, stream source tags (`Direct` / `Broadcast` / `iHeart` / `Relay` + host) & one-tap save | Search **45,000+ stations** via Radio Browser with country filters, stream source tags (`Direct` / `Broadcast` / `iHeart` / `Relay` + host & full URL tooltip) & one-tap save |
| **Audio Engine** | **Media3 ExoPlayer** + HLS + OkHttp *(fully self-contained)* with live `KB/s` telemetry | Built-in **WebView Audio + `hls.js`** *(with native macOS HLS fallback)* + Rust stream proxy *(fully self-contained)* with live `KB/s` & `kbps` telemetry |
| **Auto Volume Leveler** | Real-time two-phase ExoPlayer PCM loudness normalizer + soft limiter with live `LVL ±dB` pill *(works on phones, car head units, Bluetooth & Android Auto)*; ON by default, toggle in **⚙ Settings** | Two-phase Web Audio station loudness normalizer + soft safety limiter with live `LVL ±dB` pill *(up to +10.9 dB lift on quiet channels, zero clipping)*; ON by default, toggle via **Auto level** |
| **Interface** | Landscape **Car Split Dashboard**, draggable **Floating Mini-Player** over Google Maps/Waze, adaptive phone UI, **Android Auto** browse tree | High-contrast dark UI, transparent floating always-on-top mini widget, Windows tray / macOS menu bar quick-tune |
| **Clean Metadata & Art** | ICY / ID3 / HLS `Now Playing` cleaning + automatic high-res album art across Car UI, notifications & Android Auto *(RAM-only, zero disk cache)* | ICY & HLS ID3 `Now Playing` cleaning + automatic high-res album art in the main deck, mini widget & OS media controls *(RAM-only, zero disk cache)* |
| **Ergonomics** | Auto-resume on launch, steering-wheel Next/Prev station zapping, Waze/Maps audio ducking, tunnel auto-reconnect, keep-screen-awake toggle | Tray / menu bar controls, macOS Dock reopen, minimize-to-mini-widget option, single-instance protection |
| **Custom Stations** | Add custom HTTP/HTTPS/M3U8 streams & favorites *(persisted across APK upgrades)* | Add custom HTTP/HTTPS/M3U8 streams & favorites *(saved in `%APPDATA%\com.chuakaien.aether` on Windows or `~/Library/Application Support/com.chuakaien.aether` on macOS)* |
| **In-App Updates** | Automatic GitHub Releases check, SHA-256 verification, live progress bar & 1-tap APK install | Automatic GitHub Releases check, SHA-256 verification, 1-click self-replace & restart on Windows, quarantine-free DMG auto-open on macOS |

---

## Audio Quality Tiers

Each station card displays a quality pill formatted as **`<Tier> · <Format>`** (for example `HD · AAC 320k` or `Std · AAC+ 64k`). Because modern codecs like **AAC+ (HE-AAC)** sound far better at lower bitrates than older **MP3** streams, Pureband ranks stations using an **MP3-equivalent score** (`bitrate × codec efficiency`) rather than raw `kbps` alone:

### Tier Breakdown

| Tier | Badge Color | Equivalent Score | Typical Formats | Listening Experience & Approx. Data |
| --- | :---: | :---: | --- | --- |
| **HD** | Gold | `≥ 220` *(or FLAC)* | `FLAC`, `AAC 320k`, `HLS AAC 256k`, `MP3 320k`, `AAC+ 128k` | Best — near-transparent stereo / studio fidelity *(~90–145 MB/hr)* |
| **High** | Green | `140 – 219` | `AAC+ 96k`, `AAC 128k`, `HLS AAC 128k`, `MP3 192k`, `MP3 160k` | Crisp stereo music quality *(~45–85 MB/hr)* |
| **Std** | Blue | `85 – 139` | `AAC+ 64k`, `MP3 128k`, `MP3 96k`, `AAC 96k`, `HLS AAC 64k` | Clean everyday FM broadcast quality *(~30–60 MB/hr)* |
| **Low** | Gray | `< 85` | `AAC 48k`, `HLS AAC+ 36k`, `MP3 56k`, `AAC 32k`, `HLS AAC 24k` | Speech-friendly / mobile data-saver bitrate *(~12–22 MB/hr)* |

### Codecs & Protocols

| Label | Efficiency | What It Means |
| --- | :---: | --- |
| **FLAC** | Lossless | Uncompressed studio-grade lossless audio |
| **Opus** | `2.1×` MP3 | Ultra-efficient modern audio codec |
| **AAC+ / HE-AAC** | `2.0×` MP3 | High-efficiency AAC — `AAC+ 64k` matches roughly `MP3 128k` |
| **AAC / AAC-LC** | `1.35×` MP3 | Cleaner stereo detail than MP3 at the same bitrate |
| **MP3** | `1.0×` *(baseline)* | Classic universal broadcast codec |
| **HLS** | *(transport)* | Segmented `.m3u8` HTTP Live Streaming protocol carrying AAC or MP3 audio inside (does not change audio quality on its own) |

---

## Architecture

```text
Pureband/
├── stations.json          # Single source of truth for all 108 curated stations
├── android/               # Native Android app (Kotlin, Jetpack Compose, Media3 ExoPlayer)
│   └── app/               # Auto-syncs ../stations.json into assets on build
├── src/                   # Desktop frontend (HTML / CSS / JS, dark theme & floating mini widget)
├── src-tauri/             # Desktop Rust + Tauri v2 backend (stream proxy, ICY watcher, tray)
└── docs/                  # Station catalog, Android Car/Auto guide, build docs, changelog
```

---

## Building from Source

### Android

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

### Desktop (Windows / macOS)

```bash
npm install
npm run dev      # Development mode
npm run build    # Production bundle
```

For full prerequisites, release signing (`keystore.properties` / `AETHER_*` environment variables), and portable Windows builds, see [**`docs/BUILDING.md`**](docs/BUILDING.md).

---

## Documentation

| Document | Description |
| --- | --- |
| [**Station Catalog**](docs/STATIONS.md) | Full regional breakdown of all 108 curated stations, Top 40 slice, and Discover search |
| [**macOS Guide**](docs/MACOS.md) | Universal `.dmg` installation, Gatekeeper first-launch note, menu bar & Dock behavior |
| [**Android Car & Auto Guide**](docs/ANDROID_CAR.md) | Sideloading on car head units, Android Auto developer setup, steering-wheel controls & car settings |
| [**Build & Architecture**](docs/BUILDING.md) | Repository layout, toolchain prerequisites, signing, and build commands |
| [**Changelog**](docs/CHANGELOG.md) | Release history from `v0.14.1` back to `v0.1.0` |

---

## Contributing

Contributions are welcome—especially **station catalog updates**, broken stream fixes, and platform improvements!

- Spot a dead stream or want a station added? Open a [**Station Request / Fix**](https://github.com/chuakaien/Pureband/issues/new?template=station_request.yml) issue or edit [`stations.json`](stations.json) directly.
- Read [**`CONTRIBUTING.md`**](CONTRIBUTING.md) for development guidelines and pull request checks.

---

## License

Pureband is open-source software licensed under the [**MIT License**](LICENSE).
