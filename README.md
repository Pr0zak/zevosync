<p align="center"><img src="docs/logo.svg" width="96" alt="ZevoSync logo"></p>

# ZevoSync

Ride and bike-status tracking for e-bikes with the **DJI Avinox** drive system,
kept on the phone instead of the vendor's cloud or Strava.

An Android app downloads each ride from the bike over Bluetooth and keeps it on
the phone, with its GPS track and per-second data (speed, power, assist level,
cadence, heart rate, battery). The app shows the rides, serves the same web
dashboard to a browser on the same Wi-Fi, and backs everything up to a chosen
folder, Google Drive included.

It also [works with](#works-with) **[Home Assistant](https://github.com/Pr0zak/ha-avinox)**,
to show the bike's battery, range and rides there, and **[Avinox Ride Explorer](https://avinox-beta.avinoxride.workers.dev/)**,
a website that shows ride files in the browser.

> Independent project. Not affiliated with, endorsed by or supported by DJI,
> Avinox or any bike maker. "DJI" and "Avinox" are trademarks of their owners
> and are used here only to say which bikes this works with.
>
> Tested only on an **Amflow PL Carbon Pro** (DJI Avinox drive unit) and
> Android 17. Other Avinox bikes may record or report data differently. The
> suspension page covers the six Amflow builds and forks and shocks from FOX, Marzocchi and RockShox,
> from the makers' published settings ([docs/BIKES.md](docs/BIKES.md)); only the
> PL Carbon Pro's have been checked on a real bike.

| Suspension dials | A ride | Bike and parts |
|:---:|:---:|:---:|
| <img src="docs/screenshots/phone-tour.gif" width="240" alt="Home, then the suspension setup: the inner compression knob turned two clicks out and back"> | <img src="docs/screenshots/phone-ride.gif" width="240" alt="A ride: dragging along the elevation profile moves the marker on the map and shows the values at that point"> | <img src="docs/screenshots/phone-picker.gif" width="240" alt="Fitting a RockShox ZEB fork and Super Deluxe shock; the dials, pressures and fork travel follow"> |
| **Units and theme** | **Bike status** | **Charging** |
| <img src="docs/screenshots/phone-display.gif" width="240" alt="Switching between miles and kilometers from the header"> | <img src="docs/screenshots/phone-status.gif" width="240" alt="Tapping the bike icon opens its status sheet with Sync now and Power on"> | <img src="docs/screenshots/phone-charging.gif" width="240" alt="The battery card glowing green while the bike charges to its 80% limit, then holding at max charge"> |
| **Riding** | **Light and dark** | **Spacers and symptoms** |
| <img src="docs/screenshots/phone-discharging.gif" width="240" alt="The live battery dropping while riding, its color fading from green to amber to red"> | <img src="docs/screenshots/phone-theme.gif" width="240" alt="Switching to the light theme, going through Rides, Bike and Settings, switching back to dark and returning to Home"> | <img src="docs/screenshots/phone-symptoms.gif" width="240" alt="Setting the fork's volume spacers, then picking the symptom Fork bottoms out too easily and applying its spacer change"> |

| Home | Rides | Ride | Ride insights | Trends |
|---|---|---|---|---|
| ![Home](docs/screenshots/phone-home.png) | ![Rides](docs/screenshots/phone-rides.png) | ![Ride](docs/screenshots/phone-ride.png) | ![Ride insights](docs/screenshots/phone-insights.png) | ![Trends](docs/screenshots/phone-trends.png) |

| Merging rides | Bike | Live ride | Suspension | Settings |
|---|---|---|---|---|
| ![Merging rides](docs/screenshots/phone-merge.png) | ![Bike](docs/screenshots/phone-bike.png) | ![Live ride](docs/screenshots/phone-live.png) | ![Suspension](docs/screenshots/phone-suspension.png) | ![Settings](docs/screenshots/phone-settings.png) |

The fork and shock pages, with each part's specifications and dials:

![Fork and shock details: drawing, travel or stroke, target sag, maximum pressure, volume spacers, air valve and what each dial does](docs/screenshots/suspension-details.png)
![Fork compression and shock rebound dials: the current click, and which way is firmer, softer, faster or slower](docs/screenshots/suspension-dials.png)

The dashboard, served from the phone to a desktop browser:

![Dashboard overview](docs/screenshots/web-overview.png)
![A ride on the dashboard](docs/screenshots/web-ride.png)
![Trends on the dashboard](docs/screenshots/web-trends.png)
![Suspension setup on the dashboard](docs/screenshots/web-suspension.png)

The screenshots use made-up demo rides: a placeholder serial and routes drawn
around the Marin Headlands, California.
The dashboard address and passcode shown are examples.

## Docs

- [Troubleshooting and other bikes](docs/TROUBLESHOOTING.md)
- [Ride file format and Bluetooth protocol notes](docs/FINDINGS.md)
- [Amflow models and their suspension](docs/BIKES.md)
- [Bluetooth capture method](research/ble/README.md)
- [Development and releases](docs/DEVELOPMENT.md)
- [Privacy policy](docs/PRIVACY.md)

## What it does

- **Home:** live status over Bluetooth (battery level, range estimate, assist
  mode, temperatures, charging state and power), the max charge limit, the newest
  ride and miles per week.
- **Rides:** a list of all rides. Each ride has a map and a large chart that show
  speed, assist mode, gear, heart-rate zone, elevation or battery drain,
  synced charts, assist time and battery use per
  stretch.
- **Ride insights:** a card on each ride with up to three points compared with
  earlier rides on the same bike, such as battery used for the distance and
  climbing, pedaling and motor power on climbs, and slow pedaling on climbs.
- **Trends:** battery used per mile or km, pedaling and motor power, average
  and best 5-minute pedaling power, heart rate, and riding per week, for 90
  days, this year or all time.
- **Bike:** a drawing of the bike with the battery level and temperatures, the
  odometer, battery health, charge cycles, the bike's range estimate in each
  assist mode, the suspension setup, and power on and off.
- **Live ride:** speed, gear, assist mode, battery, cadence, power and torque
  from the bike while riding.
- **Widgets:** two for the home screen.
- **Suspension:** setup notes for the fork and shock, sag, profiles, and Ask AI
  for suggested changes (with Gemini Nano on phones that have it, or Claude
  with an Anthropic API key).
- **Dashboard:** the web dashboard, served by the phone to a browser on the
  same Wi-Fi, behind a passcode.
- **Merging:** rides recorded one after another, for example before and after a
  break, can be shown as one ride and split again. The originals are kept.
- **Backup:** a daily copy of all rides in a chosen folder, plus Export and
  Import of all rides as one zip (with a GPX track per ride). Import also reads
  the zip of [Avinox Ride Explorer](#works-with). One ride can be saved as a FIT file, and saved
  or shared as the bike's own file.
- **Integrations:** each ride can go to a health server (a self-hosted health
  tracker) after a sync. [Home Assistant](#works-with) can show the bike's battery, range, charging,
  odometer and the last ride as sensors. The same values can go to an MQTT server, for
  FHEM, openHAB, Node-RED and others: one retained topic per value, such as
  `zevosync/status/battery_pct`, with the names from the integration's
  [FORMAT.md](https://github.com/Pr0zak/ha-avinox/blob/main/docs/FORMAT.md). Health Connect, Strava, Intervals.icu and a webhook are planned.
- **Diagnostics:** the app log, and a Debug data page (off by default) with the
  values in the bike's Bluetooth messages. Both can be saved as a file, copied as
  text or shared, without the serial number or locations.

Ride data stays on the phone and in the chosen backup folder, unless an
integration is set up. Map tiles load from OpenStreetMap. Ask AI questions stay
on the phone with Gemini Nano, or go to Anthropic with an API key. With Gemini
Nano, Google's ML Kit sends Google usage data, not the questions
([privacy policy](docs/PRIVACY.md)).

## Works with

- **[Avinox (Unofficial) for Home Assistant](https://github.com/Pr0zak/ha-avinox):**
  shows the bike in Home Assistant with its own device, a card and a dashboard with
  charts per week. ZevoSync sends it the values after each sync. Its page says how
  to install it. Without it, Home Assistant shows the bike under Mobile App with
  fewer sensors.

  <img src="docs/screenshots/home-assistant-card.png" width="320" alt="The bike's card in Home Assistant: battery, charging, range in each mode, the last ride and all rides">

- **[Avinox Ride Explorer](https://avinox-beta.avinoxride.workers.dev/):**
  an independent website that shows Avinox ride files in the browser. ZevoSync
  imports its zip, and Save ride file on the ride page saves the `.proto` file it
  reads. The file holds the exact route and the bike's serial number.

## Install

ZevoSync is on its way to Google Play. Until then it installs from an APK
file (Android 11 or newer).

1. On the phone, open the newest `app-v*`
   [release](https://github.com/Pr0zak/zevosync/releases) and download
   `zevosync-<version>.apk`.
2. Open the downloaded file (from the browser's downloads or the Files app).
3. Android says the browser (or Files) is not allowed to install unknown
   apps. Tap **Settings**, turn on **Allow from this source**, go back, and
   tap **Install**.
4. If Google Play Protect warns about an unknown app, tap **More details** →
   **Install anyway**. Play Protect has not scanned apps from outside Google
   Play; the APK is built from this repository by the `release.yml` workflow.
5. Optional: turn **Allow from this source** off again for the browser or
   Files app.

Later updates install from inside the app: Settings → App → **Check for
updates**. The first time, Android asks to allow ZevoSync to install
unknown apps; allow it, then tap the update again. Android installs an update
only when it is signed with the same key as the installed app.

Then:

1. Pair the bike with the phone in the Avinox Ride app, as usual.
2. Open **ZevoSync** and allow Bluetooth and notifications.
3. Turn the bike on and tap **Sync now**. New rides are downloaded and saved
   on the phone.
4. Settings → Backup → **Choose folder**. For Google Drive, pick Drive in the
   folder picker and choose or create a folder inside My Drive.

The app checks the bike about every 15 minutes on Wi-Fi and downloads only
rides the phone does not have yet.

Something not working, or a different bike? See
[`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md).

Optional: allow **Usage access** for ZevoSync in Android's settings. The
app then leaves the bike alone while Avinox Ride is in use, since both share
the bike's Bluetooth link.

## The dashboard on the phone

Settings → Dashboard → turn on **Dashboard on Wi-Fi**. Open the address shown (for example
`http://192.0.2.50:18065`) in a browser on the same Wi-Fi and enter the
passcode from the same screen. It turns off after 60 minutes without use or
when Wi-Fi drops.

- Each time it turns on, it picks a new passcode and a random port
  (10000–32767).
- Units (mi or km) and theme (light or dark) are shared with the app: a
  switch on either side changes both.

- Only devices on that Wi-Fi can reach it; it never listens on mobile data
  or a VPN.
- The connection is plain HTTP, for a trusted home Wi-Fi only.
- Five wrong passcodes lock that device out for 15 minutes. **New passcode**
  signs every browser out.
- The Anthropic key cannot be read or changed from the browser.

## Ask AI

Suspension → Ask AI. Two AIs can answer:

- **Gemini Nano**, on the phone itself: no key, no cost, and the question stays on
  the phone. It works on phones where Android offers the model to apps: Pixel 9,
  10 and 11 (not the Pixel 9a), and some phones from other makers
  ([Google's list](https://developers.google.com/ml-kit/genai#prompt-device)).
  The app offers the download if the model is not there yet.
- **Claude**, with your own Anthropic API key, on any phone.

With a key saved, Claude answers unless Gemini Nano is picked at the top of the page.
Gemini Nano only matches the words to a list of known suspension problems; the app
then picks the dial and the direction. Claude suggests the changes itself. Every
suggestion is held inside the range of its dial, and one answer
moves a dial by at most 3 clicks and the air by at most 20%.

The Anthropic key (platform.claude.com → API Keys) is checked with
Anthropic, kept encrypted on the phone, and never shown in full again. Each question
is billed to it; the app allows 40 a day.

## How the rides are read

The bike records each ride itself. ZevoSync downloads new rides over
Bluetooth, using the bond the Avinox Ride app already made, and keeps each
ride as the bike's own `.proto` file, so a ride can be rebuilt when the
parser improves. The file format and the Bluetooth protocol notes are in
[`docs/FINDINGS.md`](docs/FINDINGS.md).

## Development

| Path | What |
|------|------|
| `phone/` | The Android app (Kotlin, Jetpack Compose, Room, Ktor for the dashboard server). Under `app/src/main/java/io/github/pr0zak/avinoxsync/`: the ride file parser and stats in `ride/`, the ride store, backup and export in `store/`, the dashboard server in `web/`. |
| `web/` | The dashboard's files (plain HTML and JS; uPlot and Leaflet vendored), bundled into the app at build time. |
| [`research/ble/`](research/ble/README.md) | Tools for reading Bluetooth captures. |
| [`docs/FINDINGS.md`](docs/FINDINGS.md) | Ride file format and Bluetooth protocol notes. |
| [`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md) | Sync messages, and what to collect for another bike. |
| [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) | Building, tests and releases. |

## Credits

- The `.proto` field map builds on
  [lucad87/avinox-setup-app](https://github.com/lucad87/avinox-setup-app) (MIT)
  and the community [Avinox Ride Explorer](https://avinox-beta.avinoxride.workers.dev/) work.
- [uPlot](https://github.com/leeoniya/uPlot) (MIT),
  [Leaflet](https://leafletjs.com/) (BSD-2-Clause),
  [osmdroid](https://github.com/osmdroid/osmdroid) and [Ktor](https://ktor.io/) (Apache-2.0),
  Saira and JetBrains Mono fonts (SIL OFL 1.1).
- Map data © OpenStreetMap contributors.
- Written with the help of [Claude Code](https://claude.com/claude-code)
  (Anthropic): most of the code, tests and docs were written by Claude and
  reviewed and tested by the author on real hardware.

## License

MIT. See [LICENSE](LICENSE).
