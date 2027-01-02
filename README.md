<div align="center">

# Goodmiles Roam

**The Android phone companion for the Goodmiles Campervan Suite — monitor your van from outside, level with ease, plan trips on the couch, and keep offline OBD2 help in your pocket.**

[![Build & Release](https://github.com/thawee/goodmiles-roam/actions/workflows/release.yml/badge.svg)](https://github.com/thawee/goodmiles-roam/actions/workflows/release.yml) [![Download APK](https://img.shields.io/badge/Download-Releases-2a5db0?logo=android&logoColor=white)](https://github.com/thawee/goodmiles-roam/releases) [![Hardware & Tech](https://img.shields.io/badge/Tech_%26_Protocol-TECHNICAL.md-475569)](TECHNICAL.md) [![Android 10+](https://img.shields.io/badge/Android-10%2B_(API_29)-3DDC84?logo=android&logoColor=white)](TECHNICAL.md)

*Built for [**Goodmiles Cabin**](https://github.com/thawee/goodmiles-cabin) (head-unit launcher) and [**Goodmiles**](https://github.com/thawee/Goodmiles) (OBD2 & maintenance dashboard) — trip sync runs over local Wi-Fi.*

</div>

---

**Already using Goodmiles Companion 2.x?** Goodmiles Roam is the new name for the same phone app. Install the signed Roam APK over Companion 2.x to keep your trips, records and Cabin pairing. Leave the existing app installed.

## Moving from Companion 1.x

**Keep the old app installed.** The public 1.x builds used different Android debug certificates. Roam uses a new package so you can check your data side by side. Subsequent signed 2.x builds update in place.

1. Finish pending edits, stop overnight watch, and close the old app. Keep it closed during the copy. On a trusted computer with Python 3 and Android platform tools, authorize USB debugging on your phone. Run these commands from this repository and use the phone serial shown by `adb devices`.

   ```sh
   adb devices
   PHONE="replace-with-your-device-serial"
   python3 tools/backup_legacy.py --serial "$PHONE" --output phone-records.json
   adb -s "$PHONE" push phone-records.json /sdcard/Download/
   ```

2. Install the signed **Goodmiles Roam** APK. Open **Today → Restore phone backup before pairing**. Select `phone-records.json` in Downloads. Restore requires an empty installation and does not merge records.
3. Compare trip stops and unsynced changes, the fuel/service/expense logbook, checklist, campsite diary, saved sensors, parked location, diesel price, water usage setting and last overnight report. Re-pair Cabin and download fresh Cabin and Goodmiles snapshots. Grant permissions and enable overnight watch again. Use only one copy to sync.
4. Store the verified backup privately, remove the transfer file from Downloads and turn off USB debugging. Future exports are under **My Van → Phone records → Save phone backup**.

The JSON file is **unencrypted** and can contain locations and Bluetooth addresses. Pairing URLs, cached remote backups/status and active watch state are excluded. The size limit is 8 MiB. The USB helper needs a debuggable 1.x build. If access fails or a record is damaged, leave the original installation intact. Never clear its storage to fix an update.

<a id="plan-a-camping-trip-in-companion-21"></a>

## Plan a camping trip in Roam

| Tab | What to do |
| --- | --- |
| **Today** | Check the next stop, Cabin connection and live van readings. Open the leveler to see calibrated pitch and roll outside the van. When disconnected, use the phone sensor and zero it locally. |
| **Explore** | Save and filter campsites, record facilities and access details, and add a place to the active trip. Review passenger suggestions before accepting them. |
| **Trips** | Keep drafts, upcoming trips and completed trips. Choose one active trip for Cabin. Preview imports, plan driving days, check weather and open an offline map. Use a navigation app for turn-by-turn directions. |
| **My Van** | Log fuel, service and expenses, sync records with Goodmiles and look up diesel fault codes offline. |
| **Journal** | Record visits, ratings, notes and photos. Review the trip summary and share selected places. Back up photos separately. Phone records include journal text but omit photo files. |

### Save a campervan spot

- **Parked there now?** In **Explore → Save this spot**, allow precise location. Roam saves a fresh GPS fix with its time and accuracy. If a spot is already nearby, Roam opens it for review.
- **Saw it on a map?** Long-press **Explore → Places map**, choose **Review place**, then **Save place**. Saved pins work offline. Import a raster MBTiles map before travelling or choose **Online** for map coverage.
- **Found it in Google Maps?** Share to **Goodmiles Roam** and choose **Your places**. Check the pin and any possible duplicates before saving. You can plan a trip later.
- **Add details later.** Tap **Edit** to record the type of stop, visit status, overnight permission, ground, shade and noise. Star favourites, add up to six photos and record a voice note of up to one minute. Spot attachments stay on this phone and are excluded from phone backups.
- **Plan a detour.** In **Trips → Days → Your places along the route**, find saved places within 10 km of the route and add one before the next stop. Roam uses straight lines between stops until you calculate a road route. Check actual access and overnight permission separately.

A passenger can tap **Save spot** in Cabin even when the phone is disconnected. Pair through **Camp → Phone remote** and enable **Send to Cabin** in Roam’s **Trips** tab to trust that Cabin for trip sync. Open Roam while connected. Cabin retains each capture until Roam confirms it has saved the spot.

Sharing favourites is off by default. Under **Explore → Share & sync**, enable **Share favourites with Cabin** to send up to 500 GPS favourites. Cabin caches their IDs, names and coordinates under **Navigation → Saved places**. Notes, photos and recordings stay private. Turn sharing off and reconnect with Roam open to clear the shared list from Cabin.

### Bring in a Google Maps trip

1. Share a place or directions from Google Maps to **Goodmiles Roam**. You can also paste links or coordinates in **Trips → Route → Import**. Choose **Open exported file** for Google lists in CSV or GeoJSON, My Maps in KML or KMZ, or GPX. Use files up to 4 MiB expanded and previews of up to 500 stops.
2. Review the stop order, names and GPS pins. **Resolve with Google** sends supported short links to Google. Automatic expansion is optional and can be turned off in Import. If Google omits a waypoint or coordinates, check the original route and add the missing details. A saved link without GPS cannot be plotted.
3. Choose **Existing**, **New trip**, **Later** or **Your places**. Possible duplicates start unchecked. Review notes before adding to a synced trip. **Later** saves a local draft. Select a saved stop and tap **Copy to trip** to bring it into another itinerary.

### Plan the drive

- In **Route**, long-press and drag a stop in the all-days view to change its position and adopt the target day. In **Days**, tap **Move** to assign a day directly.
- **Days** starts at the first stop. Offline estimates use straight-line distance × 1.25 and your average speed. **Calculate by road** sends 2–25 ordered GPS stops to the [FOSSGIS OSRM service](https://routing.openstreetmap.de/about.html), which logs requests. Results use a car profile and exclude breaks and traffic. Changing the route clears the estimate. Daily diesel follows the displayed distances. Budget and Weather use the same road calculation. Offline estimates in Budget can also include the parked van.
- Set your driving hours per day. If a day runs long, **Find a camp** selects a point near that limit. Under **Along the route**, choose a leg and slide to check nearby camps, fuel, food and attractions. Search saved places or open Google Maps and share a result back. Review overnight permissions and access before committing to a site.
- **OpenStreetMap data** accepts Overpass JSON up to 4 MiB with node coordinates or feature centres. You can also supply your own HTTPS Overpass interpreter. **Search this area** sends the selected point and category to that server. See the [Overpass usage guidance](https://dev.overpass-api.de/overpass-doc/en/preface/commons.html).
- **Limits** compares loaded van dimensions in metres against nearby tags within 750 m of the selected point. A tag may belong to a different road. Missing results never establish clearance. Roam does not check the entire route or reroute around restrictions.
- **Full map → Import MBTiles** stores one licensed raster map on the phone, up to 2 GiB. Check coverage and zoom levels before departure. Numbered pins show stop order. Online tiles use [© OpenStreetMap contributors](https://www.openstreetmap.org/copyright).
- In **Weather**, refresh forecasts for the first ten non-skipped GPS stops. Use a date such as `2027-01-07` or `Day 2` with a trip start date, and a 24-hour arrival time such as `17:30` in the phone’s time zone. Roam highlights camp conditions near arrival when forecasts cover that time. PM2.5 is a current reading.

**Plan for a night off-grid.** In **Trips → Budget**, set dates and review fuel, campsite fees and logged expenses. Enter water use and estimates for the 12 V house battery and 24 V air-conditioning battery separately. These are manual projections. They do not measure a battery or predict future engine charging.

**Invite a passenger.** In **Days → Share itinerary**, send an editable copy of stop names, days, types and coordinates. The recipient imports it into Roam and can share changes back. Review returned stops before adding them. This exchange skips private notes, fees, progress and skipped stops. It does not merge simultaneous edits. For a single recommendation, share a place suggestion through Android. The recipient reviews it in Roam, accepts it into Explore and chooses **Add to trip** to change the itinerary. A suggestion never changes the driver's route automatically. Check names and coordinates before sharing.

---

## Check the phone during a trip

Open **App status** even before pairing. **Copy status** and **Share report** include startup, connection timing, memory, pending items, save failures and recent uncaught crashes. The phone retains up to 64 crash timestamps for seven days. Android system kills and hangs are outside that count.

When paired, the normal Cabin status request carries only three extra counts for pending items, save failures and recent crashes. Cabin shows these under **Settings → System → Diagnostics → System health**. Refresh within a minute of a successful poll. Keep a private copy before restarting the app, which resets connection timing and poll totals.

## Campervan routine

- **Before departure** — Sync vehicle records in **My Van**. In **Trips**, check coordinates, download forecasts under **Weather** and save the offline trip sheet under **Packing**. Each trip keeps one snapshot with stops, notes, GPS, available fuel estimates and previously downloaded forecasts with their retrieval time. Save again after changes. Download maps separately in your navigation app.
- **Drive** — The phone header follows the active Cabin screen. Drive, Camp and Sleep describe the dashboard, Camp panel and night clock. They do not indicate ignition or motion. The phone’s local fuel estimate uses the latest logged mileage and assumes a 75 L tank when no size was imported. A partial fill suspends the estimate.
- **Camp** — Edit litres used per day beside a fresh water reading. The displayed days are an estimate. Rate each campsite visit in the diary. Revisit groups entries by coordinates rounded to four decimals, falling back to the name when GPS is missing.
- **Sleep** — Turn on Watch tonight separately. Roam can listen for missing broadcast sensors while Cabin is online. For single-connection batteries and fridges, turn off the head unit and confirm the phone receives readings. Losing Wi-Fi alone does not ensure that Bluetooth was released. The overnight report compares the first and last battery percentages received.
- **After the trip** — Enter trip meter kilometres to calculate baht per kilometre from the expense list since the last reset. Use Van sync to retry queued service and fuel entries. Only records individually confirmed by Goodmiles leave the queue. Older versions may save a record without confirming it. Update Goodmiles and retry before entering it again.

## Pair Cabin and sync a trip

1. Connect the phone and head unit to the same trusted Wi-Fi network or van hotspot. In **Cabin → Camp**, open **Phone Remote**. Keep the pairing link private.
2. Open **Roam → Today → Pair Cabin**. Use the pairing URL from the QR code or the local connection offered by Roam. Confirm the head unit's address before accepting a shared link.
3. Open **Trips**, check the active itinerary and tap **Send to Cabin**. This shares the active stops, coordinates, booking notes, fees, packing and progress. Other trips and journal photos stay on the phone.
4. Keep Roam open. It checks for changes about every ten seconds and shortly after edits. Use **Sync now** to retry or **Pause** to stop automatic sync. Older Cabin builds require manual sync.
5. On Cabin, review the next stop, navigate, mark it visited or skip it. Check tonight's campsite and tick packing items. Reopen Roam after an offline stretch and check the last sync time.

If both devices changed the same information, review both itineraries. **Use phone** replaces Cabin's trip. **Use Cabin** saves the phone version as a draft before switching. For the first pairing, compare routes while parked.

---

## Documentation

- **[Technical & Protocol Guide](TECHNICAL.md)** — local HTTP/mDNS API contract, architecture, and Gradle build/test commands.
- **[Goodmiles Cabin](https://github.com/thawee/goodmiles-cabin)** — campervan & road-trip Android head-unit home launcher.
- **[Goodmiles](https://github.com/thawee/Goodmiles)** — Android head-unit OBD2 dashboard, fuel range, and maintenance tracker.
