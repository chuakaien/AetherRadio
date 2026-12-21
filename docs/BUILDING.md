# Build & Architecture Guide

## Repository Layout

| Path | Description |
| --- | --- |
| [`stations.json`](../stations.json) | Single source of truth for all 108 curated radio stations (shared by Windows, macOS, and Android) |
| [`src/`](../src/) | Desktop frontend (vanilla HTML / CSS / JS, high-contrast dark theme, main window & floating mini widget) |
| [`src-tauri/`](../src-tauri/) | Desktop Rust + Tauri v2 backend (localhost stream proxy, ICY metadata watcher, Radio Browser client, system tray) |
| [`android/`](../android/) | Native Android app (Kotlin, Jetpack Compose, Media3 ExoPlayer + HLS + OkHttp, `MediaLibraryService` for Android Auto) |
| [`docs/`](./) | Project documentation |
| [`.github/`](../.github/) | GitHub Actions CI/CD workflows and issue/PR templates |

---

## Building Desktop (Windows / macOS)

### Prerequisites
- **Rust** (`rustup` + MSVC Build Tools on Windows; Xcode Command Line Tools on macOS)
- **Node.js** 20+ (for `@tauri-apps/cli`)

### Commands
```bash
npm install
npm run dev      # Run in development mode
npm run build    # Build native Windows (.exe / .msi) or macOS (.app / .dmg) bundle
```

### Standalone Windows Build (Single `.exe`)
```bash
npx tauri build --no-bundle
```
- Binary output: `src-tauri/target/release/aether.exe` (fully self-contained when built with MSVC—no VLC or external DLLs required).

### macOS Universal Build (Apple Silicon + Intel `.dmg`)
```bash
rustup target add aarch64-apple-darwin x86_64-apple-darwin
npx tauri build --target universal-apple-darwin --bundles dmg
```
- Bundle output: `src-tauri/target/universal-apple-darwin/release/bundle/dmg/AetherRadio_<version>_universal.dmg`.
- Optional Apple Developer signing & notarization in CI uses standard Tauri secrets (`APPLE_CERTIFICATE`, `APPLE_CERTIFICATE_PASSWORD`, `APPLE_SIGNING_IDENTITY`, `APPLE_ID`, `APPLE_PASSWORD`, `APPLE_TEAM_ID`); when omitted, builds are ad-hoc signed.

### Rust Unit Tests
```bash
cd src-tauri
cargo test --lib
```

---

## Building Android

### Prerequisites
- **JDK 17 or 21** (recommended: Eclipse Temurin or Microsoft OpenJDK 21)
- **Android SDK** (`compileSdk 36`, `build-tools 34+`)

### Commands
```bash
cd android
./gradlew testDebugUnitTest assembleRelease
```

- **Auto-Synced Stations:** Gradle's `syncStationsJson` task automatically copies `../stations.json` into `android/app/src/main/assets/stations.json` before every build.
- **Release APK Output:** `android/app/build/outputs/apk/release/app-release.apk`

### Release Signing (Optional)

If no signing config is supplied, `assembleRelease` falls back to debug signing so local contributor builds remain immediately installable.

For signed release builds, supply credentials via **either** environment variables or a gitignored `android/keystore.properties` file:

**Option 1 — Environment Variables:**
```bash
export AETHER_KEYSTORE="/path/to/aether-release.jks"
export AETHER_STORE_PASSWORD="your-store-password"
export AETHER_KEY_ALIAS="aether"
export AETHER_KEY_PASSWORD="your-key-password"
```

**Option 2 — `android/keystore.properties` (gitignored):**
```properties
storeFile=/path/to/aether-release.jks
storePassword=your-store-password
keyAlias=aether
keyPassword=your-key-password
```
