<div align="center">

# Goodmiles Companion

**The Android phone companion for the Goodmiles Campervan Suite — monitor your van from outside, level with ease, plan trips on the couch, and keep offline OBD2 help in your pocket.**

[![Build & Release](https://github.com/thawee/goodmiles-companion/actions/workflows/release.yml/badge.svg)](https://github.com/thawee/goodmiles-companion/actions/workflows/release.yml) [![Download APK](https://img.shields.io/badge/Download-Latest_APK-2a5db0?logo=android&logoColor=white)](https://github.com/thawee/goodmiles-companion/releases/latest) [![Hardware & Tech](https://img.shields.io/badge/Tech_%26_Protocol-TECHNICAL.md-475569)](TECHNICAL.md) [![Android 10+](https://img.shields.io/badge/Android-10%2B_(API_29)-3DDC84?logo=android&logoColor=white)](TECHNICAL.md)

*Built for [**Goodmiles Cabin**](https://github.com/thawee/goodmiles-cabin) (head-unit launcher) and [**Goodmiles**](https://github.com/thawee/Goodmiles) (OBD2 & maintenance dashboard) — 100% local, zero cloud, zero ads.*

</div>

[![Goodmiles Companion overview: 4 phone tabs for live Cabin monitoring, outside-the-van leveler, couch trip planning with Google Maps Share Sheet and GPX/KML sync, and offline OBD2/diesel DTC guide](infographic/goodmiles-companion-features.png)](TECHNICAL.md)

---

## Moving from Companion 1.x

**Keep the old app installed.** The public 1.x builds used different Android debug certificates. Companion 2 uses a new package so you can check your data side by side. Subsequent signed 2.x builds update in place.

1. Finish pending edits, stop overnight watch, and close the old app. Keep it closed during the copy. On a trusted computer with Python 3 and Android platform tools, authorize USB debugging on your phone. Run these commands from this repository and use the phone serial shown by `adb devices`.

   ```sh
   adb devices
   PHONE="replace-with-your-device-serial"
   python3 tools/backup_legacy.py --serial "$PHONE" --output phone-records.json
   adb -s "$PHONE" push phone-records.json /sdcard/Download/
   ```

2. Install the signed **Goodmiles Companion 2** APK. Open **Cabin → Restore phone backup before pairing**. Select `phone-records.json` in Downloads. Restore requires an empty installation and does not merge records.
3. Compare trip stops and unsynced changes, the fuel/service/expense logbook, checklist, campsite diary, saved sensors, parked location, diesel price, water usage setting and last overnight report. Re-pair Cabin and download fresh Cabin and Goodmiles snapshots. Grant permissions and enable overnight watch again. Use only one copy to sync.
4. Store the verified backup privately, remove the transfer file from Downloads and turn off USB debugging. Future exports are under **Van & DTC → Phone records → Save phone backup**.

The JSON file is **unencrypted** and can contain locations and Bluetooth addresses. Pairing URLs, cached remote backups/status and active watch state are excluded. The size limit is 8 MiB. The USB helper needs a debuggable 1.x build. If access fails or a record is damaged, leave the original installation intact. Never clear its storage to fix an update.

## What it does

- **Ignition-Off Direct BLE Camp Watch & Live Cabin Monitor (`Cabin` tab):** When the head unit is on, auto-discovers Goodmiles Cabin over Wi-Fi/hotspot (`_goodmiles-cabin._tcp.`) for live **Goodmiles OBD** telemetry, **coffee-break reminders**, **Tonight weather & PM2.5**, **camp devices**, and **Before Leaving** ticks. When you turn off the van's ignition at camp and the head unit powers down, **Ignition-Off Direct BLE Watch** reads your **24V JK BMS battery**, **BLE `1234` compressor fridge**, and **BTHome v2 temperature/water/12V shunt sensors** directly on your phone — yielding BLE back automatically when the head unit restarts. Turn on **Watch tonight** before you sleep: it keeps watching while the phone is locked and rings at alarm volume if a device warns or sends nothing for 15 minutes. Use **Test alarm** first, allow all-night battery use, and keep the phone near the van and on its charger. It is a convenience, not a safety alarm.
- **Outside-the-Van Leveler (`Leveler` tab):** Streams live calibrated pitch° & roll° from your head unit's tilt sensor at 2.5 Hz so you can stand outside beside the tires placing wheel leveling blocks. Automatically falls back to your phone's own tilt sensor (with local zeroing) when disconnected.
- **Couch Trip Planner, Overnight Weather/PM2.5, Diesel Budget & Camp Diary (`Trip & Sync` tab):** Plan ordered GPS stops, estimate **road distance, diesel litres, Baht fuel cost, and refuel stops** from your van's real `km/L`, fetch **overnight low °C, rain & PM2.5** for every stop before leaving home, tick off your **Home Pre-Trip Packing Checklist**, and rate visited campsites (1–5 ★, fees, shade, 4G signal, shore power, notes) in your offline **Campsite Diary**.
- **2-Way Pump Fill-Up, Service & Expense Logger + Offline DTC Guide (`Van & DTC` tab):** Log diesel fill-ups right at the pump, record workshop services, and track road-trip expenses standalone on your phone — updating `km/L` and tank range immediately and sending queued entries over local Wi-Fi with the Van sync button — plus search the built-in **offline OBD2 & Hyundai diesel fault code guide** with zero signal.

---

## Check the phone during a trip

Open **App status** even before pairing. **Copy status** and **Share report** include startup, connection timing, memory, pending items, save failures and recent uncaught crashes. The phone retains up to 64 crash timestamps for seven days. Android system kills and hangs are outside that count.

When paired, the normal Cabin status request carries only three extra counts for pending items, save failures and recent crashes. Cabin shows these under **Settings → System → Diagnostics → System health**. Refresh within a minute of a successful poll. Keep a private copy before restarting the app, which resets connection timing and poll totals.

## Campervan routine

- **Before departure** — Sync vehicle records in Van & DTC. In Trip, review service, documents, engine codes and packing. Add coordinates for each stop and save the offline trip sheet. It stores one local snapshot with notes, GPS points and any available fuel estimate. Replace it after changes. Download offline maps separately in your navigation app.
- **Drive** — The phone header follows the active Cabin screen. Drive, Camp and Sleep describe the dashboard, Camp panel and night clock. They do not indicate ignition or motion. The phone’s local fuel estimate uses the latest logged mileage and assumes a 75 L tank when no size was imported. A partial fill suspends the estimate.
- **Camp** — Edit litres used per day beside a fresh water reading. The displayed days are an estimate. Rate each campsite visit in the diary. Revisit groups entries by coordinates rounded to four decimals, falling back to the name when GPS is missing.
- **Sleep** — Turn on Watch tonight separately. Companion can listen for missing broadcast sensors while Cabin is online. For single-connection batteries and fridges, turn off the head unit and confirm the phone receives readings. Losing Wi-Fi alone does not ensure that Bluetooth was released. The overnight report compares the first and last battery percentages received.
- **After the trip** — Enter trip meter kilometres to calculate baht per kilometre from the expense list since the last reset. Use Van sync to retry queued service and fuel entries. Only records individually confirmed by Goodmiles leave the queue. Older versions may save a record without confirming it. Update Goodmiles and retry before entering it again.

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
