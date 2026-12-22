# Avinox — how ride and bike data gets to the phone

Notes from reverse engineering the DJI Avinox drive unit's Bluetooth link and
the **Avinox Ride** Android app (`com.avinox.ride`, v1.4.3), on the owner's own
bike and phone. ZevoSync is built on these findings. This is an independent
project, not affiliated with or endorsed by DJI or Avinox.

Last updated: 2026-12-22.

## What comes live and what comes after the ride

ZevoSync talks to the bike directly over Bluetooth (BLE). No cloud, no
account, and Avinox Ride does not need to be running.

**Live, about once a second** (message `57/09`, §2):

- battery %
- charging, time left to the max charge, and whether a ride is being recorded
- the bike's GPS position
- assist mode (Off, Eco, Trail, Turbo, Auto, Boost)
- HR assist on/off
- drive unit and battery temperature

**After the ride:** speed, cadence, rider and motor power, torque, gear,
distance, altitude, heart rate, rider energy and odometer. The bike records
each ride itself and stores it as a file. The phone downloads the file over
BLE once the ride is finished (§3, §4).

**Speed, cadence and power are not pushed live to ZevoSync.** Checked on
2026-12-22 with an 80-second recorded ride while ZevoSync was in front: the
bike kept sending the same status messages about once a second, and none of
their bytes carried speed, cadence, power, torque or gear when compared with
the ride file. The GPS position does update while riding (0.7 m mean
difference from the ride file), so an approximate speed can be worked out from
it. Not tested: whether Avinox Ride asks for more than ZevoSync does during a
ride.

## 1. Connecting

- Vendor service `0000FFF0-0000-1000-8000-00805F9B34FB`:
  **FFF5** (handle 0x10, write / write without response) phone → bike,
  **FFF4** (0x12, notify) bike → phone, FFF3 (0x15, notify) unused.
- The traffic is plain **DJI DUML**, not encrypted at the app level. The BLE
  link itself is bonded and encrypted. Avinox Ride carries NIST P-256
  constants, but no key exchange was seen.
- A second app on the same phone reuses Avinox Ride's bond (bonds belong to
  the phone, not the app) and needs no handshake: requests get answers
  within ~0.3 s. Both apps share one link, so ZevoSync stays off it while
  Avinox Ride is in use.
- A reader on another device (Pi, ESP32) would need its own bond through
  "Tap Pair on bike control display". Untested.

DUML v1 frame:

```
55 | len(10 bits)+ver | crc8 | src | dst | seq(le16) | type | cmd_set | cmd_id | payload | crc16
```

crc8 init `0x77`, crc16 init `0x3692`. The phone is `0x02`, the drive unit
`0x05`; `0x27` (the Bluetooth part, awake while the bike is off), `0x0b`
(charging) and `0x03` also answer. Almost everything is cmd_set `0x57`
(e-bike). Below, `57/09` means cmd_set 0x57, cmd_id 0x09.

## 2. Live status: `57/09`

The bike pushes a 66-byte `57/09` about once a second while connected and
switched on.

| Bytes | Meaning |
|-------|---------|
| 0 | battery % |
| 1 | charging (0/1) |
| 2–17 | two f64 LE, longitude then latitude (−361.0 until the bike has a fix) |
| 14 bit 0 | HR assist on/off |
| 47, 51 | f32 LE temperatures in °C (drive unit, battery) |
| 56 | noisy value, unknown. 2026-12-22: 37–58 at rest, 67–85 from the start of the recording until pedalling stopped, then about 44–57. High even while standing still before setting off, so not speed or power |
| 57 | assist mode: 0 Off, 1 Eco, 2 Trail, 3 Turbo, 4 Auto, 5 Boost |
| 58–59 | u16 LE: seconds left until the max charge, 0 when not charging. The lowest value while charging is 60, also sent when the battery is already at or above the limit |
| 60 | 0 normally; 1 for a few seconds after switching on and after a recording ends, 2 also seen once; unknown |
| 61 | ride recording: 0 not recording, 1 or 3 recording. Starts at 1 and changed to 3 after 39 s and 126 s in two rides; the reason is unknown |

Byte 61 was read as "charger connected" until 2026-12-22. It matches the start
and end of rides 1077 and 1089 and the start of ride 1076, and it was 1 and
then 3 during a ride with no charger connected. The October charging test ran
while ride 1076 was being recorded.

Bytes 58–59 were read as charging power in W until 2026-12-22. In October they
fell from 902 to 762 in 134 s with the limit at 80 %, and went to 60 when the
limit was set to 70 % with the battery at 70 %. On 2026-12-22, at 79 %, they
read 3030 with the limit at 95 % and 60 with the limit at 70 %.

A connected charger that is not charging has not been found in any message.
With the battery above the limit and the charger plugged in, no `57/09` byte
except the noisy byte 56 changed until the limit was raised. Charging started
about 2 s after that.

`57/0b` (7 bytes) comes with nearly every `57/09` since 2026-12-22 and is
absent from the October captures. It is all 0 when not charging, parked or
riding. While charging, bytes 1–2 (u16 LE) fell from 428 to 389 in 20 s and
went to 0 about 2 s before charging stopped, byte 3 was 60 and byte 6 was 1.
What bytes 1–3 measure is unknown.

`57/23` (11 bytes) is an event push; its byte 4 also flips with HR assist.
`21/06` is a 1 Hz heartbeat counter.

The GPS position is private: never publish raw `57/09` payloads.

## 3. Downloading rides

The bike keeps its recent rides and serves them as files, byte-identical to
the `cloud_ride_rec_*.proto` files Avinox Ride saves.

1. `57/13 [00]` → bike answers two u32: the first and last stored ride number.
2. `57/14 [00 <u32 ride>]` → a 130-byte ride summary (start and end Unix time
   at bytes 1 and 5).
3. `57/14 [01 <u32 ride>]` selects the ride for download.
4. `00/2a` phone → bike `08 07 "/sdcard" 09 01 <n>` opens the transfer. The
   bike answers (cmd_type 0x20) `01 <u32 size> <u8 len> <name> …`, then data
   chunks `04 <u32 index> <256 bytes>`. The phone acks each with cmd_type 0xC0
   `00 <u32 …>`.

On each connect Avinox Ride also sets the bike's clock (`00/4a`, UTC
y/m/d/h/m) and sends `07/45` (39 bytes with the account ID and the account
e-mail in plain text). ZevoSync sends neither, and downloads work without them.
On 2026-12-22 the bike's clock was 150 s behind the phone, so ride start and
end times were 150 s early. In October it was about 16 s behind.

Never publish captures: they contain that e-mail.

## 4. Ride file format

251-byte header, then frames to the end of the file. All little-endian.

Header:

| Offset | Type | Meaning |
|--------|------|---------|
| 0x00 | u32 | magic `0xA5A5A5A5` |
| 0x06 | u32 | ride number |
| 0x0A | u32 | start (Unix s) |
| 0x0E | u32 | end (Unix s) |
| 0x16 | f32 | total ascent (m) |
| 0x1A | f32 | total descent (m) |
| 0x6E | 18 bytes | drive-unit serial (NUL-padded ASCII) |

Frame: u16 type `0x02EB`, u16 payload length, then a protobuf sample. About
one sample per second. Read frames until the end of the file rather than
trusting a count (some files have one extra frame).

Sample fields (community field numbers, checked against Strava FIT exports;
not official). Divide the raw value by the scale. A missing field means no
value, not 0.

| Field | Channel | Scale |
|-------|---------|-------|
| 7 | speed | /100 (km/h) |
| 8 | assist level (0 Off, 1 Eco, 2 Trail, 3 Turbo, 4 Auto, 5 Boost) | — |
| 9 | cadence | /100 |
| 10 | motor torque | /100 |
| 11 | rider torque | /100 |
| 12 | total torque | /100 |
| 13 | rider power | /100 (W) |
| 14 | motor power | /100 (W) |
| 15 | total power | /100 (W) |
| 22 | gear | — |
| 23 | distance | /1000 (km) |
| 31 | latitude | f64 bit pattern |
| 32 | longitude | f64 bit pattern |
| 36/37/38 | IMU x/y/z | f32 bit pattern |
| 39 | altitude | /100 (m), signed |
| 40 | gradient | /100 (%), signed |
| 41 | temperature | /100 (°C); −99900 = none |
| 42 | pressure | /100 |
| 51 | heart rate | — |
| 52 | rider energy | /1000 (kJ) |
| 71 | battery | % |
| 72 | timestamp | Unix s |
| 73 | odometer | /1000 (km) |
| 75 | event | enum |

GPS doubles arrive as 64-bit patterns above 2^53: keep them as 64-bit
integers and reinterpret as f64 (not through a JavaScript Number).

Checked on 36 rides (Feb–Oct 2026): all parse, and the odometer rises steadily
from ride to ride (521 → 1321.6 km).

## 5. Controls

ZevoSync sends these only when the rider taps the matching button.

| Action | Request |
|--------|---------|
| Wake the drive unit | `57/0a [00]` → `0x27`; `0x05` answers ~5 s later |
| Power on | `57/80 [22 01 00]` → `0x05` |
| Power off | `57/80 [22 01 01]` → `0x05`; silent ~5 s later |
| Read max charge | `57/07 [26]` → `0x0b`, answer `[00 26 01 <percent>]` |
| Set max charge | `57/06 [26 01 <percent>]` → `0x0b` (70, 80, 95 or 100 %) |

With the bike switched off its Bluetooth part still accepts a connection and
`0x27` sends `57/01 [02]` once a second, but the drive unit stays silent until
woken.

## 6. Not yet understood

- `57/90` pages `00`–`13` and most `57/07` sub-pages: settings read on
  connect. Pages `03 04 05 06 10` (74 bytes) may be support curves per
  assist mode (not checked).
- `57/07` sub `32` → `0x05`: a u16 at bytes 3–4 moved 738 → 740 → 739 around
  charging (pack voltage or energy?).
- `00/4f` (233/265 bytes) and `00/01` (30 bytes, version info in ASCII):
  contents not decoded.

## 7. Other routes looked at

- **Avinox Ride's files on the phone.** Rides are cached at
  `/sdcard/Android/data/com.avinox.ride/files/ebike/data/<bike>/cloud_ride_rec_<serial>_<n>.proto`.
  Android 11+ keeps other apps out of that folder, so reading it needs adb.
  ZevoSync did this (first over its own wireless adb, before that through
  Shizuku) until it switched to Bluetooth; that code was removed on
  2026-12-10.
- **Cloud API.** Every request is signed with a key inside the app. Using it
  would mean pulling that key out, which breaks with app updates and goes
  against the terms. Not used.
- **App logs** (`files/logs/*.log`): encrypted.
- **Export from Avinox Ride:** none; it only syncs to Strava and Komoot.
- **ANT+:** owners report the bike does not broadcast an e-bike profile to
  Garmin head units; what the bike uses ANT+ for
  is not confirmed.
- **Emulator:** Avinox Ride is 32-bit ARM only, has a Play licence check, and
  the emulator has no Bluetooth.
- **EU Data Act request** (support@avinox-ebike.com): a one-off export as
  `.txt`/`.csv`/`.db`. Ref: https://www.avinox-ebike.com/terms/eu-data-act

## 8. Prior art

- [`lucad87/avinox-setup-app`](https://github.com/lucad87/avinox-setup-app)
  (MIT): the `.proto` parser this work builds on, which credits the "Avinox
  Ride Explorer" community effort for the field numbers.
- eMTB forum threads on export limits and a mention of BLE sniffing.
