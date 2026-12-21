# Android Car Head Unit & Android Auto Guide

AetherRadio for Android (`android/`) is a native **Kotlin + Jetpack Compose + Media3 ExoPlayer** app engineered specifically for **aftermarket Android car head units** (Android 8.0+ / API 26+) and **Android Auto**, while adapting cleanly to phones.

<p align="center">
  <img src="screenshots/android-car-dashboard.png?v=0.12.0" alt="AetherRadio Android Car Split Dashboard" width="760" />
</p>

---

## Installation

### Aftermarket Android Car Head Unit
1. Download **`AetherRadio-v0.13.0-android.apk`** from [GitHub Releases](https://github.com/chuakaien/AetherRadio/releases/latest) directly in the head unit's browser, or copy the `.apk` to a USB flash drive.
2. Open the `.apk` in the head unit's File Manager.
3. If prompted, enable **Allow from this source / Install unknown apps** and tap **Install**.
4. Open **AetherRadio** — no VLC or external audio apps are required.

### Android Auto (from Phone)
1. Install **`AetherRadio-v0.13.0-android.apk`** on your Android phone.
2. Because sideloaded APKs aren't installed from Google Play, enable sideloaded apps in Android Auto:
   - Open **Android Auto** settings on your phone → scroll to **Version** and tap it 10 times to enable **Developer mode**.
   - Tap the top-right **⋮** menu → **Developer settings** → check **Unknown sources**.
3. Connect your phone to your car (wired or wireless Android Auto) and open **AetherRadio** from the Android Auto media drawer.

---

## Car Features & Behavior

| Feature | How It Works |
| --- | --- |
| **Car Split Dashboard** | On landscape screens (`>= 640dp` width), the left dock stays anchored with a large hero album cover, live track marquee, and driver-safe **Prev / Play-Pause / Next / Favorite** controls; the right side shows generous category tabs and 2–3 column station cards. |
| **Floating Overlay over Maps / Waze** | Tap the crimson **Float** button in the top bar (or enable **Auto-float over Maps / Waze** in **⚙ Settings**) to float a draggable mini-player directly over Google Maps, Waze, or any other app—even on head units without split-screen. Includes sharp square album art, scrolling song title, live `KB/s`, transport controls, a 1-tap Favorites/Top 40 station switcher, and a collapse-to-bubble button. Remembers its screen position across restarts. |
| **Auto-Resume on Launch** | Enabled by default. Opening AetherRadio automatically tunes back into your last played station. Toggle anytime via the **⚙ Settings** button. |
| **Auto Volume Leveler** | Enabled by default. A real-time ExoPlayer PCM loudness normalizer + soft limiter automatically boosts quiet streams (up to +12 dB) and tames overly loud stations without clipping—working reliably across all phones, aftermarket head units, Bluetooth, and Android Auto. Toggle anytime in **⚙ Settings**. |
| **Steering Wheel Buttons** | `Next` and `Previous` on your steering wheel always jump directly to the next/previous station in your active tab (with wrap-around) instead of restarting the current live stream. |
| **Navigation & Call Audio Focus** | Automatically ducks volume during **Waze** / **Google Maps** turn-by-turn voice prompts and pauses/resumes cleanly for phone calls. |
| **Tunnel / Carpark Auto-Reconnect** | If 4G/5G drops momentarily in a tunnel or basement carpark, AetherRadio automatically retries with gentle backoff (up to 5 attempts) and displays `RECONNECTING` status. |
| **Keep Screen Awake** | Optional toggle in **⚙ Settings** (ON by default) that keeps the head unit display awake while AetherRadio is visible and actively playing. |
| **Clean Now Playing Metadata** | Automatically parses ICY / ID3 / HLS live track metadata, cleans raw iHeartRadio attribute strings (`text="..." song_spot="M"` → `Artist - Song`), and suppresses promos/ads across the dashboard, Bluetooth car cluster, and Android Auto. |
| **Android Auto Browse Tree** | Exposes **Top 40**, **Favorites**, **Singapore**, **Malaysia**, **China & HK/TW**, **JP & KR**, **West**, and **All Stations** in Android Auto, plus voice search (*"Hey Google, play KIIS 102.7 on AetherRadio"*). |
