# Security Policy

> **Truckn Map** is an unofficial personal fork of [CoMaps](https://codeberg.org/comaps/comaps). It is not signed, distributed, or supported by the official CoMaps team.

## Reporting Vulnerabilities

- **Truckn Map-specific code** (driving profiles, Quick Home, alternative routes, TomTom incident pins/list, Open-Meteo weather widget, custom workflows): open an issue or report privately via this repository's GitHub **Security** tab (`https://github.com/ransford09/truckn-map/security`).
- **Upstream CoMaps core code** (map engine, routing core, OSM data handling, shared UI): please report directly to the upstream CoMaps project at [codeberg.org/comaps/comaps](https://codeberg.org/comaps/comaps) or `security@comaps.app`.

## Verifying Releases

Official CoMaps APK signing fingerprints do **not** apply to Truckn Map builds. To verify a downloaded `TrucknMap-arm64.apk`, compare its SHA-256 digest against the checksum published on the [latest release page](https://github.com/ransford09/truckn-map/releases/tag/custom-latest):

```bash
sha256sum TrucknMap-arm64.apk
```

## Automated Security Scans

Every push to `custom-fork` or `main` runs [`.github/workflows/security-scans.yml`](.github/workflows/security-scans.yml):

- **CodeQL (Java/Kotlin):** Static security analysis for common vulnerability patterns.
- **Gitleaks:** Scans git history and diffs for accidentally committed API keys or secrets.
- **Android Permissions & Outbound URL Audit:** Logs manifest permissions and outbound `http://`/`https://` endpoints found in Truckn Map's custom Java code to the workflow run summary.
