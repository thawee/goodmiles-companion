# Goodmiles Companion — Technical & Hardware Guide

- **Package / Application ID:** `io.github.thawee.goodmiles.companion`
- **Minimum Android:** Android 10 (API 29) · **Target/Compile SDK:** API 37
- **Tech Stack:** Kotlin, Jetpack Compose Material 3, Android `NsdManager` (mDNS/DNS-SD), `HttpURLConnection`, zero-dependency `SimpleJson`, no cloud backend, no analytics.

## Local protocol with Goodmiles Cabin

Goodmiles Cabin's **Phone remote** dialog (`CampRemoteServer`) advertises `_goodmiles-cabin._tcp.` over mDNS with TXT record `token=<80-bit-hex>`. Goodmiles Companion resolves the host/port/token automatically and calls:

- `GET /<token>/api/status` — live JSON snapshot (Goodmiles OBD, Tonight weather + PM2.5, calibrated head-unit pitch/roll leveler, Camp devices, Before Leaving checklist)
- `GET /<token>/api/backup` — download Camp backup JSON (`goodmiles-cabin-camp-backup` v1)
- `POST /<token>/api/checklist` — toggle a checklist item
- `POST /<token>/api/link` — add a camp link (`https://...`)
- `POST /<token>/api/spot` — add a coordinate camp spot
- `POST /<token>/api/places` — upload a `.gpx` or `.kml` file

Because the head unit owns the single active Bluetooth connection to JK BMS batteries and BLE `1234` compressor fridges, relaying live telemetry over local Wi-Fi lets both the head unit and phone monitor simultaneously without fighting over BLE slots.

## Build & test

```sh
export JAVA_HOME=$HOME/Library/Java/JavaVirtualMachines/temurin-21.0.12.1/Contents/Home
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleRelease
```

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Release APK: `app/build/outputs/apk/release/app-release-unsigned.apk`
