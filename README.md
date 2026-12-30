<div align="center">

# Goodmiles Companion

**The Android phone companion for the Goodmiles Campervan Suite — monitor your van from outside, level with ease, plan trips on the couch, and keep offline OBD2 help in your pocket.**

[![Build & Release](https://github.com/thawee/goodmiles-companion/actions/workflows/release.yml/badge.svg)](https://github.com/thawee/goodmiles-companion/actions/workflows/release.yml) [![Download APK](https://img.shields.io/badge/Download-Latest_APK-2a5db0?logo=android&logoColor=white)](https://github.com/thawee/goodmiles-companion/releases/latest) [![Hardware & Tech](https://img.shields.io/badge/Tech_%26_Protocol-TECHNICAL.md-475569)](TECHNICAL.md) [![Android 10+](https://img.shields.io/badge/Android-10%2B_(API_29)-3DDC84?logo=android&logoColor=white)](TECHNICAL.md)

*Built for [**Goodmiles Cabin**](https://github.com/thawee/goodmiles-cabin) (head-unit launcher) and [**Goodmiles**](https://github.com/thawee/Goodmiles) (OBD2 & maintenance dashboard) — 100% local, zero cloud, zero ads.*

</div>

[![Goodmiles Companion overview: 4 phone tabs for live Cabin monitoring, outside-the-van leveler, couch trip planning with Google Maps Share Sheet and GPX/KML sync, and offline OBD2/diesel DTC guide](infographic/goodmiles-companion-features.png)](TECHNICAL.md)

---

## What it does

- **Live Cabin Monitor & Phone Alerts (`Cabin` tab):** Auto-discovers Goodmiles Cabin on your van's Wi-Fi/hotspot via local mDNS (`_goodmiles-cabin._tcp.`) — or paste the Phone Remote QR URL — to watch live **Goodmiles OBD** status, **Tonight weather & PM2.5**, **JK BMS battery** (with sunrise charge projection), **compressor fridge**, **BTHome v2 sensors**, **fresh & grey water tanks**, and interactive **Before Leaving** checklist ticks. Fires phone notifications whenever a device enters a warning state.
- **Outside-the-Van Leveler (`Leveler` tab):** Streams live calibrated pitch° & roll° from your head unit's tilt sensor at 2.5 Hz so you can stand outside beside the tires placing wheel leveling blocks. Automatically falls back to your phone's own tilt sensor (with local zeroing) when disconnected.
- **Couch Trip Planning & Sync (`Trip & Sync` tab):** Share any Google Maps link or `geo:` pin from your phone's Share Sheet straight to **Send to Goodmiles Cabin**, queue camp spots offline at home, upload `.gpx` / `.kml` waypoint files straight to the head unit, and save an off-unit copy of your Camp JSON backup on your phone.
- **Goodmiles Van Mirror & Offline DTC Guide (`Van & DTC` tab):** Import a Goodmiles Maintenance backup JSON to inspect odometer, km/L economy, estimated tank range, and upcoming service countdowns at a workshop counter — and search the built-in **offline OBD2 & Hyundai diesel fault code guide** with zero signal.

---

## How it connects (no cloud, no Bluetooth conflicts)

1. Put your **Android phone** and **Android head unit** on the same Wi-Fi network or van hotspot.
2. On the head unit, open **Goodmiles Cabin → Camp** and tap the **Phone Remote** icon in the header.
3. Open **Goodmiles Companion** on your phone — it auto-discovers `GoodmilesCabin` in seconds (or paste the QR URL shown on the head unit).
4. Because Goodmiles Cabin holds the single BLE connection to your JK BMS battery and compressor fridge and relays readings over local Wi-Fi, **both the dashboard and your phone stay live simultaneously** without fighting over Bluetooth.

---

## Documentation

- **[Technical & Protocol Guide](TECHNICAL.md)** — local HTTP/mDNS API contract, architecture, and Gradle build/test commands.
- **[Goodmiles Cabin](https://github.com/thawee/goodmiles-cabin)** — campervan & road-trip Android head-unit home launcher.
- **[Goodmiles](https://github.com/thawee/Goodmiles)** — Android head-unit OBD2 dashboard, fuel range, and maintenance tracker.
