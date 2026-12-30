# ZevoSync privacy policy

Last updated: 30 December 2026

ZevoSync is a free, open-source Android app that downloads rides from an
e-bike with the DJI Avinox drive unit over Bluetooth and keeps them on your
phone. It is made by one person (GitHub user Pr0zak) and is not affiliated
with DJI, Avinox or any bike maker.

## What the app collects

Nothing is collected by the developer. The app has no accounts, no
analytics, no advertising and no crash reporting service. The developer has
no server and never receives your rides, your settings or your location.

One part of the app, Google's ML Kit, sends usage data to Google; see "Ask AI
with Gemini Nano" below.

## What stays on your phone

- Rides downloaded from your bike: GPS track, speed, power, cadence, heart
  rate, battery, assist levels and temperatures.
- Bike details: the bike's Bluetooth name and the drive unit's serial
  number.
- Your settings, suspension setup and any keys or tokens you enter. Keys
  and tokens are encrypted with the Android Keystore.

This data is excluded from Android's cloud backup. Uninstalling the app
deletes it.

## When data leaves your phone

Only through features you turn on or start yourself, and two that run on their
own: the search for Home Assistant on your Wi-Fi and, in the GitHub version,
the update check:

| Feature | What is sent | To whom |
|---|---|---|
| Ride maps | Map tile requests, which show which area you are viewing | OpenStreetMap's tile servers ([their privacy policy](https://osmfoundation.org/wiki/Privacy_Policy)) |
| Daily backup | A zip of your rides and settings, without keys | The folder you choose, for example in Google Drive |
| Rides file export | The same zip | Wherever you save or share it |
| Save or share ride file | One ride as the bike recorded it: the exact route with times, heart rate if recorded, and the bike's serial number | Wherever you save it, or the app or person you share it with |
| Web dashboard | Your rides, to a browser on the same Wi-Fi, after it enters the passcode | Devices on your local network |
| Ask AI with Claude | Your suspension setup and the riding conditions you describe | Anthropic, using your own API key ([their privacy policy](https://www.anthropic.com/legal/privacy)) |
| Health server | Every ride: its numbers, the route, heart rate and the values during the ride, and the bike's serial number | A server address you enter |
| Home Assistant | Battery level and health, range, charging, charge limit and cycles, odometer, the bike's serial number, the last ride's start time, distance, time, climb, speed, cadence, battery use, heart rate, power, energy and time in each mode, and every ride's start time, distance, climb and moving time; no location | The Home Assistant you connect to |
| MQTT | The same values as for Home Assistant, but only totals instead of every ride, and without the serial number; no location | The MQTT server address you enter |
| Finding Home Assistant | A search on your Wi-Fi for its address, for 15 seconds when you open Settings while it is not connected | Devices on your local network |
| Share log | The app's log with the serial, the bike's name, addresses, folder names, locations, keys and dates removed; you see it first | Wherever you save, copy or share it |
| Share report (Debug data page) | The values the bike sends, without locations or the serial; you see it first | Wherever you save, copy or share it |
| Update check (GitHub version only) | A request for the latest release | GitHub |

### Ask AI with Gemini Nano

On phones that have Gemini Nano, Ask AI can use it instead of Claude. Your
question, your suspension setup and the answer are processed on the phone and
are not sent to Google or anyone else.

The app reaches Gemini Nano through Google's ML Kit. ML Kit sends Google data
about its own use: the device model and Android version, the app's name and
version, device and installation identifiers, how long a request took, the size
of the question and answer, and error codes. Google uses it for diagnostics and
usage analytics ([ML Kit's data disclosure](https://developers.google.com/ml-kit/android-data-disclosure),
[Google's privacy policy](https://policies.google.com/privacy)). The app checks
through ML Kit whether the phone has Gemini Nano when the Ask AI page is
opened, in the app or on the dashboard.

## Permissions

- **Nearby devices (Bluetooth):** to connect to your paired bike.
- **Notifications:** to show sync results and the running dashboard.
- **Usage access (optional):** to see whether the Avinox Ride app was used in
  the last minutes, so ZevoSync does not interrupt its Bluetooth link.
- **Internet and network state:** for the features in the table above.

## Children

The app is not directed at children.

## Changes and contact

Changes to this policy are published in this file, with the date above.
Questions: open an issue at https://github.com/Pr0zak/zevosync/issues.
