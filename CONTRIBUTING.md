# Contributing to ChuaWave

Thank you for your interest in contributing to **ChuaWave** by **ChuaLabs**! Whether you're fixing a broken stream URL, adding a great radio station, or improving the Android or Desktop apps, your help is appreciated.

---

## Adding or Fixing Stations

All curated stations live in [`stations.json`](stations.json) and are automatically shared by both the Desktop and Android builds.

Each station entry follows this schema:

```json
{
  "id": "unique-kebab-case-id",
  "name": "Station Display Name",
  "location": "City, CC",
  "country": "CC",
  "language": "English",
  "genre": "Pop / Hits",
  "format": "AAC+ 64k",
  "url": "https://example.com/live-stream.aac",
  "top40": false
}
```

### Station Checklist
- `id` is unique and lowercase kebab-case.
- `url` uses `http://` or `https://` and has been verified to play reliably without geo-blocking failures where possible.
- `country` uses a standard 2-letter ISO code (e.g. `SG`, `MY`, `CN`, `HK`, `TW`, `JP`, `KR`, `AU`, `US`, `GB`).
- Set `"top40": true` only for flagship Top 40 / CHR chart-hits stations.
- Update station counts in [`docs/STATIONS.md`](docs/STATIONS.md) if adding/removing entries.

---

## Development Setup

See [`docs/BUILDING.md`](docs/BUILDING.md) for full prerequisites.

### Running Tests

**Desktop (Rust):**
```bash
cd src-tauri
cargo test --lib
```

**Android (Kotlin / JUnit):**
```bash
cd android
./gradlew testDebugUnitTest
```

---

## Pull Request Guidelines

1. Fork the repository and create a descriptive branch (`fix/stream-url`, `feat/sleep-timer`, etc.).
2. Keep changes focused and clean—avoid unrelated formatting churn.
3. Run the relevant unit tests before opening a PR (CI will also validate `stations.json`, Android unit tests + debug APK, and Rust unit tests).
4. Never commit keystores (`*.jks`, `*.keystore`), `keystore.properties`, or secrets.
5. Clearly describe what changed and how you tested it in the PR description.
