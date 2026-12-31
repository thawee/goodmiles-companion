# Goodmiles Companion — Technical & Hardware Guide

- **Package / Application ID:** `io.github.thawee.goodmiles.companion`
- **Minimum Android:** Android 10 (API 29) · **Target/Compile SDK:** API 37
- **Tech Stack:** Kotlin, Jetpack Compose Material 3, Android `NsdManager` (mDNS/DNS-SD), `HttpURLConnection`, zero-dependency `SimpleJson`, no cloud backend, no analytics.

## Local protocol with Goodmiles Cabin

Goodmiles Cabin's **Phone remote** dialog (`CampRemoteServer`) advertises `_goodmiles-cabin._tcp.` over mDNS with TXT record `token=<80-bit-hex>`. Goodmiles Companion resolves the host/port/token automatically and calls:

- `GET /<token>/api/status` — live JSON snapshot (Goodmiles OBD + coffee-break status, Tonight weather + PM2.5, calibrated head-unit pitch/roll leveler, Camp devices, Before Leaving checklist)
- `GET /<token>/api/backup` — download Camp backup JSON (`goodmiles-cabin-camp-backup` v1, also auto-imports BLE device addresses for Ignition-Off Direct BLE Watch)
- `GET /<token>/api/goodmiles-backup` — download Goodmiles Maintenance & Vehicle Papers JSON backup
- `POST /<token>/api/goodmiles-entries` — push phone-logged pump fill-ups and workshop service records into Goodmiles (`TelemetryProvider` `apply_companion_entries`)
- `GET` / `POST /<token>/api/trip` & `POST /<token>/api/trip/stop` — sync ordered multi-stop Road-Trip Plan and GPS auto-visit progress
- `POST /<token>/api/checklist` — toggle a checklist item
- `POST /<token>/api/link` — add a camp link (`https://...`)
- `POST /<token>/api/spot` — add a coordinate camp spot
- `POST /<token>/api/places` — upload a `.gpx` or `.kml` file

While Cabin Wi-Fi is connected, the head unit owns the single active Bluetooth connection to JK BMS batteries and BLE `1234` compressor fridges and relays telemetry over Wi-Fi. When the head unit powers off with the ignition, Companion's **Direct BLE Monitor** (`DirectBleMonitor.kt`) passively listens to BTHome v2 (`0xFCD2`) sensors/tanks/12V shunts and sequentially polls JK BMS (`0xFFE0`) and BLE `1234` fridges, yielding automatically when Cabin Wi-Fi reconnects.

## Build & test

```sh
export JAVA_HOME=$HOME/Library/Java/JavaVirtualMachines/temurin-21.0.12.1/Contents/Home
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleRelease
```

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `app/build/outputs/apk/release/app-release-unsigned.apk`
