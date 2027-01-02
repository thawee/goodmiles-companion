# Goodmiles Roam — Technical & Hardware Guide

- **Application ID** `io.github.thawee.goodmiles.companion.stable` (debug adds `.debug`). The original 1.x ID remains available for side-by-side migration.
- **Minimum Android:** Android 10 (API 29) · **Target/Compile SDK:** API 37
- **Tech Stack:** Kotlin, Jetpack Compose Material 3, Android `NsdManager` (mDNS/DNS-SD), `HttpURLConnection`, Room, `SimpleJson`, no cloud backend, no analytics.

## Local protocol with Goodmiles Cabin

Goodmiles Cabin's **Phone remote** dialog (`CampRemoteServer`) advertises `_goodmiles-cabin._tcp.` over mDNS with TXT record `token=<80-bit-hex>`. Goodmiles Roam resolves the host/port/token automatically and calls:

- `GET /<token>/api/status` — live JSON snapshot (Goodmiles OBD + coffee-break status, Tonight weather + PM2.5, calibrated head-unit pitch/roll leveler, Camp devices, Before Leaving checklist)
- `GET /<token>/api/backup` — download Camp backup JSON (`goodmiles-cabin-camp-backup` v1, also auto-imports BLE device addresses for Ignition-Off Direct BLE Watch)
- `GET /<token>/api/goodmiles-backup` — download Goodmiles Maintenance & Vehicle Papers JSON backup
- `POST /<token>/api/goodmiles-entries` — push phone-logged pump fill-ups and workshop service records into Goodmiles (`TelemetryProvider` `apply_companion_entries`)
- `GET` / `POST /<token>/api/trip` & `POST /<token>/api/trip/stop` — sync ordered multi-stop Road-Trip Plan and GPS auto-visit progress
- `POST /<token>/api/checklist` — toggle a checklist item
- `POST /<token>/api/link` — add a camp link (`https://...`)
- `POST /<token>/api/spot` — add a coordinate camp spot
- `POST /<token>/api/places` — upload a `.gpx` or `.kml` file

While Cabin Wi-Fi is connected, the head unit owns the single active Bluetooth connection to JK BMS batteries and BLE `1234` compressor fridges and relays telemetry over Wi-Fi. When the head unit powers off with the ignition, Roam's **Direct BLE Monitor** (`DirectBleMonitor.kt`) passively listens to BTHome v2 (`0xFCD2`) sensors/tanks/12V shunts and sequentially polls JK BMS (`0xFFE0`) and BLE `1234` fridges, yielding automatically when Cabin Wi-Fi reconnects.

### Active trip sync v2

Roam sends `X-Goodmiles-Trip-Sync: 2` on GET and POST to `/<token>/api/trip`. Cabin returns a snapshot with a revision even after a trip is cleared. A v2 POST includes `If-Match: "<revision>"`. Cabin checks the revision and commits the update before acknowledging it. A stale revision returns HTTP 412. Refresh and compare changes before retrying. Older servers without revision support use manual sync.

The phone stores trips in Room and imports the existing single itinerary and packing list on upgrade. Only the active trip participates in sync. Permission is tied to the paired URL. While Roam is visible it checks shortly after an edit and about every ten seconds. A saved common version lets it merge independent changes, including Cabin visits and phone packing edits. Conflicting routes require an explicit choice. A pending change stays local until acknowledged.

Use a trusted hotspot. The token grants access over local HTTP. A phone backup includes a portable planner snapshot and saved places, and excludes pairing authorization, sync baselines and journal photo files. Pair again after restoring. A passenger's shared suggestion requires review and a separate action to add it to the route.

### Watch tonight

`NightWatchService` is a foreground service (`connectedDevice`, plus `location` before Android 12) that runs until the user stops it. Every minute it looks for Cabin on Wi-Fi: if Cabin answers, it uses Cabin's readings and leaves Bluetooth alone; otherwise it scans and polls directly. Scans use filters because Android stops unfiltered ones while the screen is off, and restart every 5 minutes because Android sidelines long ones. `NightWatch.kt` holds the alarm rules: each problem rings once, the same problem stays quiet for 30 minutes if it comes and goes, and 15 minutes without a reading counts as a problem. The service resumes after Android restarts it, but after a phone reboot it resumes only when the app is opened.

## Phone storage recovery

Phone documents are written through a synced temporary file and atomic replacement. Before a valid document changes, its last saved generation is retained as `<name>.previous`. If the current JSON is damaged or unreadable, Roam opens that previous generation when available and shows a warning; recent edits may be missing. A damaged source is preserved as `<name>.damaged` before a later save replaces it. These copies stay in app-private storage and are removed if app data is cleared or the app is uninstalled. They are local recovery copies, not an external backup.

If a write fails, the newest changes stay in memory and **Retry saving** retries all affected documents. Keep the app open until this succeeds: unsaved edits cannot be guaranteed after process termination or a full disk. **Today → App status** reports pending saves, recovered documents, sensor watch state and sync counts. **Copy status** excludes pairing addresses, locations and personal records. Today also distinguishes saved Cabin status from a live connection; older cached status without a receipt timestamp is shown with an unknown contact time.

## Build & test

```sh
export JAVA_HOME=$HOME/Library/Java/JavaVirtualMachines/temurin-21.0.12.1/Contents/Home
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleRelease
```

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `app/build/outputs/apk/release/app-release-unsigned.apk`

## Release signing

Roam keeps the signed Companion 2.x application ID, signing key and local storage. Publish both update manifests with each stable release. Roam reads `goodmiles-roam-update.json`. Existing Companion builds request `goodmiles-companion-update.json` and require the old repository URL in that file. Both manifests refer to the same signed APK. Keep GitHub’s redirect from the former repository name in place.

The SHA-256 of the release certificate is pinned in `tools/release-cert.sha256`. Keep the original PKCS12 file and password under `~/.android/goodmiles-companion/` outside source control, with a separate encrypted offline backup. Losing this key prevents future in-place upgrades. Never regenerate it for a routine release.

From this repository, set `ANDROID_HOME`, run `./gradlew :app:assembleRelease`, then `bash tools/sign-release.sh /private/output/path/roam.apk`. The script aligns and verifies the release APK before copying it to the destination. It rejects missing CI secrets and a different signing identity.

To provision an empty repository secret set, authenticate GitHub CLI for `thawee/goodmiles-roam` with repository Secrets read/write and run `bash tools/configure-release-secrets.sh`. The helper will stop if any of the four secrets already exists. For a partial setup, check the key fingerprint and fill only missing entries. Use the base64 of `release.p12` for `ANDROID_KEYSTORE_BASE64`, the file password for `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_PASSWORD`, and `goodmiles-companion` for `ANDROID_KEY_ALIAS`. Publish a fresh version tag only after a signed upgrade test.

Portable backups use an allowlist, a size limit and a SHA-256 checksum for accidental corruption. Only import your own trusted files. Restoration writes a new directory and inactive settings first. A single rename activates both, and the activity reloads the stores. The old package keeps its own data. See the README for the user steps.
