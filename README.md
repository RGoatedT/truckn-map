# Truckn Map

> **Unofficial personal fork of [CoMaps](https://codeberg.org/comaps/comaps) ([comaps.app](https://comaps.app/)).**
> This repository and its builds are **not** affiliated with, endorsed by, or supported by the CoMaps project.

Truckn Map (`app.comaps.custom.fdroid`) is a customized Android build of CoMaps tailored for everyday driving and heavy semi-truck routes while staying offline-first and privacy-focused.

> [!WARNING]
> **Safety Disclaimer:** Offline CoMaps / Truckn Map routing does **not** enforce bridge weight limits (`maxweight`), axle loads, hazardous-material restrictions, or low clearances (`maxheight`). Always follow posted road signs, DOT restrictions, and legal commercial truck routes.

## Changes from Upstream CoMaps

In accordance with the Apache License 2.0 (Section 4(b)), the major modifications made in this fork are:

- **Driving Profiles (`Car`, `Semi Loaded`, `Semi Empty`):**
  - **Car:** Standard routing with no speed cap.
  - **Semi Loaded (>80,000 lb):** Avoids Interstates/motorways by default, applies a 60 mph governor cap for ETA calculations, and allows unpaved/gravel farm lanes by default.
  - **Semi Empty (<80,000 lb):** Allows Interstates/motorways with a 60 mph governor cap.
  - Each profile stores independent routing avoidance flags (`Motorway`, `Toll`, `Dirty`, `Ferry`) and screen widget toggles. Tap the profile button to switch profiles; long-press to quick-toggle between **Car** and **Semi Loaded**.
- **Quick Home Button:** One-tap home routing directly from the main map screen.
- **Offline Alternative Routes:** Generates up to 3 penalty-based route options on-device, with a fix preventing GPS updates from resetting a custom (non-current-location) starting point during route preview.
- **Opt-In Live Traffic & Tappable Incident Pins (TomTom BYOK):**
  - **Off by default** and requires your own TomTom API key.
  - Rounds the route bounding box outward to a coarse `0.05°` grid so exact endpoints are never sent to TomTom; incident matching runs on-device.
  - Displays color-coded native map pins along the selected route (**Red:** accidents, road closures, major delays; **Orange:** moderate delays, lane closures, road work; **Yellow:** minor delays/hazards).
  - Tap any pin for full TomTom details (severity, delay, road, `From → To` stretch, affected length, event descriptions, reported/expected end times).
  - Tap the traffic summary line on the route card to open an ordered list of incidents along the route and jump straight to any pin on the map.
- **Opt-In Weather & Rural Coordinates HUD:**
  - **Off by default**; uses [Open-Meteo](https://open-meteo.com/) with no API key required.
  - Rounds coordinates to `0.1°` (~7 mi) with a 15-minute memory-only cache.
  - Defaults to US units (`°F, mph, in`) with optional Metric (`°C, km/h, mm`), plus a forecast dialog and a tap-to-copy GPS coordinates widget.
- **Configure Screen (Per Profile) & Navy Blue Theme:**
  - Toggle the weather widget, GPS coordinates widget, Quick Home button, Driving Profile button, and keep-screen-on behavior independently per profile.
  - Single **Navy Blue** UI theme (`app.comaps.custom.fdroid`).
- **Build & Packaging:**
  - Standalone GitHub Actions release workflow (`.github/workflows/build-custom-apk.yaml`) publishing `arm64` Android APKs.
  - Automated security checks (`.github/workflows/security-scans.yml`).
  - Android startup fallback guard in `libs/indexer/map_style.cpp` and `libs/map/framework.cpp` for unbundled map styles.

## Download

Latest pre-built Android APK (`arm64-v8a`):

- **Releases page:** https://github.com/ransford09/truckn-map/releases/tag/custom-latest
- **Direct file:** `TrucknMap-arm64.apk` (SHA-256 checksum listed on the release page)

## Privacy & Security

- **No analytics, telemetry, or tracking.**
- External network features are strictly **opt-in** and off by default:
  - **TomTom Traffic API (`api.tomtom.com`):** Only called when enabled with your own API key (`0.05°` coarse bounding box).
  - **Open-Meteo Weather API (`api.open-meteo.com`):** Only called when enabled (`0.1°` rounded coordinates, 15-min memory-only cache).
- Automated checks run on pushes to `custom-fork` and `main` via [`.github/workflows/security-scans.yml`](.github/workflows/security-scans.yml):
  - **CodeQL** (Java/Kotlin static analysis)
  - **Gitleaks** (secret scanning)
  - **Android permissions & custom outbound URL audit**
- See [`SECURITY.md`](SECURITY.md) for reporting vulnerabilities and verifying APK checksums.

## License & Attribution

Truckn Map is distributed under the **Apache License, Version 2.0**. See [`LICENSE`](LICENSE) and [`NOTICE`](NOTICE) for full license terms and copyright notices.

- Based on **[CoMaps](https://codeberg.org/comaps/comaps)** ([comaps.app](https://comaps.app/)) — an open-source, community-driven offline maps project.
- Built on the heritage of **Organic Maps** and map data from **[OpenStreetMap](https://www.openstreetmap.org/copyright)** contributors.
- Third-party libraries under `3party/` and `tools/` keep their respective licenses.
- If you want to support the upstream CoMaps project, please visit [comaps.app/donate](https://www.comaps.app/donate).
