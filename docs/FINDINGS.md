# Avinox Bluetooth findings

What the DJI Avinox drive unit sends over Bluetooth, what each value means, and
what the bike records in its ride files. Independent project, not affiliated
with or endorsed by DJI or Avinox.

## At a glance

| Data | Live | In the ride file |
|------|:----:|:----:|
| Battery % | yes | yes |
| GPS position | yes | yes |
| Assist mode | yes | yes |
| Drive unit and battery temperature | yes | not found |
| Temperature from another sensor on the bike | not found | yes |
| Charging, charging power, and time left to the max charge | yes | not found |
| Battery health and charge cycles | yes | not found |
| Range estimate in each assist mode | yes | not found |
| Heart rate monitor connected | yes | not found |
| Heart rate control settings | when they change, or when asked (`57/23 [05]`) | not found |
| Ride being recorded | yes | no |
| Speed, cadence, gear | yes, once turned on (`57/84`) | yes |
| Rider and motor power, torque | yes, once turned on (`57/84`) | yes |
| Odometer | yes, when asked (`57/12`) | yes |
| Distance, altitude, gradient | not found | yes |
| Heart rate, rider energy | not found | yes |

- "Live" is what the bike sends to ZevoSync about once a second without being
  asked. There are two exceptions: `57/84` is off until a setting turns it on,
  and `57/12` answers a request. ZevoSync turns `57/84` on while its Live ride
  or Debug data screen is open.
- "Not found" means that no known live message, or no known field of the ride
  file, contains it. Both have parts that are not decoded.
- The bike records the heart rate from a connected monitor. The live messages
  are only known to say whether a monitor is connected.
- No live message is known to show a charger that is connected but not charging.
- The bike records each ride itself. The file can be downloaded once the ride
  has ended.

## 1. Connecting

| Item | Value |
|------|-------|
| Service | `0000FFF0-0000-1000-8000-00805F9B34FB` |
| Phone → bike | `FFF5` (write) |
| Bike → phone | `FFF4` (notify) |
| Protocol | DJI DUML, not encrypted by the app |
| Pairing | ZevoSync uses the phone's existing bond with the bike, made by Avinox Ride. No other sign-in |

Each message is one DUML frame:

```
55 | length (10 bits) + version | crc8 | from | to | sequence (u16) | type | set | id | payload | crc16
```

crc8 starts at `0x77`, crc16 at `0x3692`. All numbers are little-endian.

| Address | Part |
|---------|------|
| `0x02` | phone |
| `0x05` | drive unit |
| `0x0b` | charging |
| `0x27` | Bluetooth part, awake while the bike is off |

Messages are written below as `set/id`, so `57/09` is set `0x57`, id `0x09`.

## 2. Live messages

### `57/09`: status, about once a second

| Byte | Meaning |
|------|---------|
| 0 | battery % |
| 1 | charging: 0 no, 1 yes |
| 2–9 | longitude (f64), −361 when there is no GPS fix |
| 10–17 | latitude (f64), −361 when there is no GPS fix |
| 25, bit 0 | wireless shifter 1 (left) connected |
| 25, bit 1 | wireless shifter 2 (right) connected |
| 25, bit 2 | front tire sensor connected. Never seen on |
| 25, bit 3 | rear tire sensor connected. Never seen on |
| 25, bit 4 | heart rate monitor connected |
| 29, 30 | front and rear tire pressure, unit unknown. Both 30 without sensors |
| 31–46 | range estimates, probably km (eight u16): full battery then current charge, for Eco, Trail, Turbo and Auto |
| 47–50 | drive unit temperature, °C (f32) |
| 51–54 | battery temperature, °C (f32) |
| 55 | battery health, % |
| 56 | GPS signal strength. 0 without a GPS fix, sometimes also with one |
| 57 | assist mode: 0 Off, 1 Eco, 2 Trail, 3 Turbo, 4 Auto, 5 Boost, higher numbers for modes made in the Avinox Ride app |
| 58–59 | seconds left to the max charge (u16). 0 when not charging, never below 60 while charging |
| 60 | lock state: usually 0; 1 or 2 for a short time after power on or the end of a recording |
| 61 | ride recording: 0 no, 1 or 3 yes |
| 62 | SIM card inserted: 1 yes. 0 has not been seen |
| 64–65 | battery charge cycles (u16) |

The names of bytes 25, 29–46, 55, 56, 60, 62 and 64–65 come from the Avinox Ride
app. The app calls the wireless shifters "dials".

### `57/84`: ride data, 10 times a second

Off by default. The setting belongs to the drive unit (`0x05`):

| Action | Message |
|--------|---------|
| Read the setting | `57/07 [1c]`, answer `[00 1c 01 <0 or 1>]` |
| Turn on | `57/06 [1c 01 01]` |
| Turn off | `57/06 [1c 01 00]` |

All values are whole numbers. The names come from the Avinox Ride app; the
values marked "checked" match the ride file.

| Byte | Meaning | |
|------|---------|---|
| 0 | always 0 so far | |
| 1–8 | counter in milliseconds (u64) | |
| 9 | assist mode, same numbers as `57/09` byte 57 | checked |
| 10–11 | highest motor power, W (u16) | |
| 12–13 | highest rider power, W (u16) | |
| 14–15 | motor power, W (u16) | checked |
| 16–17 | rider power, W (u16) | checked |
| 18–19 | highest motor torque, Nm (u16) | |
| 20–21 | highest rider torque, Nm (u16) | |
| 22–23 | motor torque, Nm (u16) | checked |
| 24–25 | rider torque, Nm (u16) | checked |
| 26–27 | highest speed, km/h (u16) | |
| 28–29 | highest cadence, rpm (u16) | |
| 30–31 | speed, km/h (u16) | checked |
| 32–33 | cadence, rpm (u16) | checked |
| 34 | gear, 0 until the first one is known | checked |

### `57/0b`: charging, about once a second

All 0 when not charging.

| Byte | Meaning |
|------|---------|
| 1–2 | charging power, probably W (u16) |
| 3–4 | seconds left (u16), probably to 80%. Never below 60 while charging |
| 6 | charging: 0 no, 1 yes |

Bytes 0 and 5 have always been 0.

### `57/23`: heart rate control, sent when a setting changes

| Byte | Meaning |
|------|---------|
| 1 | accessory setting: 5 is heart rate control |
| 4 | heart rate control: 0 off, 1 on. The same byte in the answer to `57/23 [05]` |
| 5–6 | target heart rate, bpm (u16) |
| 7–8 | allowed difference from the target, bpm (u16) |
| 9–10 | maximum heart rate, bpm (u16) |

### `57/12`: odometer

Ask the drive unit (`0x05`) with `57/12 [00]`. Bytes 1–4 of the answer are the
odometer in meters (u32), the same number as field 73 in the ride file. It keeps
counting during a ride. The other bytes have always been 0.

### `57/07 [30]`: assist modes

Ask the drive unit (`0x05`). The answer is the list of modes with their names:

| Byte | Meaning |
|------|---------|
| 0–1 | `00 30` |
| 2–3 | length of the rest (u16) |
| 4–5 | number of modes (u16) |
| 6 on | the modes, one after another |

Each mode is its number (u16), its color (red, green, blue), the length of its
name and the name. Auto has the number 4, Eco 1, Trail 2 and Turbo 3, the same
as in the live messages and the ride file. Modes made in the Avinox Ride app
are in the list too, with higher numbers, such as 20. The live messages and the
ride file have only the number.

### Other messages

| Message | Meaning |
|---------|---------|
| `57/01` | sent once a second by the Bluetooth part, also while the bike is off |
| `21/06` | counter, once a second |

`57/09` contains the bike's position. Do not publish raw messages.

## 3. Downloading a ride

| Step | Message | Result |
|------|---------|--------|
| 1 | `57/13 [00]` | first and last stored ride number (two u32) |
| 2 | `57/14 [00 <ride>]` | ride summary: start at byte 1, end at byte 5 (Unix time) |
| 3 | `57/14 [01 <ride>]` | selects the ride |
| 4 | `00/2a [08 07 "/sdcard" 09 01 <n>]` | starts the download |

The bike then sends these `00/2a` messages, which the phone acknowledges with
type `0xC0`:

| First byte | Content |
|------------|---------|
| `01` | file size (u32) and name |
| `04` | block number (u32) and up to 256 bytes of the file |
| `03` | MD5 of the whole file |

The bike sends a few blocks, then waits until the phone acknowledges the highest
block number up to which it has them all. Acknowledging more often makes the
download faster; Avinox Ride does it about every 100 ms.

Ride times come from the bike's own clock, which can be wrong. Avinox Ride sets
it on each connection (`00/4a`); ZevoSync does not.

On every connection Avinox Ride also sends `07/45` to `0x05`, and repeats it
until the bike answers `00 01`. ZevoSync does not send it. The payload is two
strings, each with its length in one byte in front:

| Part | Content |
|------|---------|
| first | a 16-character ID, letters and digits; where it comes from is not known |
| second | the account e-mail in plain text |

DJI's Osmo cameras pair with the same message, where `00 01` means already
paired.

What the bike does when a new device pairs. Found by
[tenteb](https://github.com/Pr0zak/zevosync/issues/8) with an ESP32 on an Amflow
PX:

| The new device sends | The bike |
|----------------------|----------|
| `07/45` with the ID that Avinox Ride sends on the owner's phone | answered `00 01` at first, and the pairing stayed; after the phone was paired again, it answered `00 02`, and the pairing was gone |
| `07/45` with a new ID | does not answer and disconnects at once; the pairing is gone |
| `07/45` with an empty ID | rejects it |
| no `07/45` | disconnects after about 39 to 44 seconds; the pairing is gone |
| no `07/45`, but powers the bike off (`57/80`) before that time | keeps the pairing; the ESP32 can connect again and read values. The ESP32 ends each connection itself after 35 seconds |

A phone paired through Avinox Ride is not disconnected after that time, even
though ZevoSync does not send `07/45`.

Not known: how the bike learns a new ID, and whether it keeps more than one. Do
not publish captures of this traffic: they hold the ID and the e-mail.

## 4. Ride file

A header, then about one sample per second. All little-endian. The header is
251 bytes long in versions 8 and 9 and 163 bytes in version 6.

### Header

| Offset | Type | Meaning |
|--------|------|---------|
| 0x00 | u32 | always `0xA5A5A5A5` |
| 0x04 | u8 | file version |
| 0x06 | u32 | ride number |
| 0x0A | u32 | start (Unix time) |
| 0x0E | u32 | end (Unix time) |
| 0x16 | f32 | total ascent, m |
| 0x1A | f32 | total descent, m |
| 0x6E | 18 bytes | drive unit serial (text) |

### Samples

Each sample is `0x02EB` or `0x00EB` (u16), the message length (u16), a protobuf message and
2 more bytes that the length does not include. Read to the end of the file; the
number of samples can differ by one from the expected count. A missing field
means no value, not 0.

| Field | Meaning | Divide by |
|-------|---------|-----------|
| 7 | speed, km/h | 100 |
| 8 | assist mode, same numbers as live byte 57 | |
| 9 | cadence | 100 |
| 10 | motor torque | 100 |
| 11 | rider torque | 100 |
| 12 | total torque | 100 |
| 13 | rider power, W | 100 |
| 14 | motor power, W | 100 |
| 15 | total power, W | 100 |
| 22 | gear | |
| 23 | distance, km | 1000 |
| 31 | latitude (f64 bits) | |
| 32 | longitude (f64 bits) | |
| 36, 37, 38 | motion sensor x, y, z (f32 bits) | |
| 39 | altitude, m (signed) | 100 |
| 40 | gradient, % (signed) | 100 |
| 41 | temperature, °C; −99900 means none. Not the drive unit or battery temperature of the live status `57/09`. Usually changes every 20 minutes | 100 |
| 42 | pressure | 100 |
| 51 | heart rate | |
| 52 | rider energy, kJ; a counter that can carry on from the ride before, so take the first value off | 1000 |
| 71 | battery % | |
| 72 | time (Unix time) | |
| 73 | odometer, km | 1000 |
| 75 | event | |

Read latitude and longitude as 64-bit integers first. A JavaScript Number loses
digits.

### Merged rides

Merging rides in Avinox Ride writes one more ride file to its folder on the
phone. The original files stay. The merged file holds the samples of all its
rides in order, with their original times and no samples for the pause between
them. It differs from the originals in these places:

| Where | Merged file |
|-------|-------------|
| file name | the ride number is negative: minus the time of the merge, in Unix milliseconds |
| header, ride number | the lowest 32 bits of that negative number |
| header, start and end | start of the first ride, end of the last |
| field 5 | always 8; not in the originals |
| field 23, distance | keeps counting from the ride before |
| field 52, rider energy | each ride's values are added to the last value of the ride before, including energy the counter carried over, so take each ride's first value off separately |
| field 75, event | 3 on the last sample of each ride but the last one, where the original has 2 |

The numbers of the original rides are not in the file. Their samples have the
same times, so they can be found by time.

The bike does not have the merged ride, so it cannot be downloaded over
Bluetooth.

## 5. Controls

ZevoSync powers the bike on or off and sets the max charge only when the rider
does so in the app. It reads the max charge by itself while connected, and a
sync sends the wake message when the drive unit does not answer.

| Action | Message | Sent to |
|--------|---------|---------|
| Wake the drive unit | `57/0a [00]` | `0x27` |
| Power on | `57/80 [22 01 00]` | `0x05` |
| Power off | `57/80 [22 01 01]` | `0x05` |
| Read max charge | `57/07 [26]` | `0x0b` |
| Set max charge | `57/06 [26 01 <percent>]` | `0x0b` |

Max charge can be 70, 80, 95 or 100%. The drive unit takes about 5 seconds to
answer after waking, and to go silent after power off.

## 6. Unknown

| Item | What is known |
|------|---------------|
| `57/09` bytes 25–28 | bits 5 and 17 have always been on |
| `57/09` byte 61 | why it changes from 1 to 3 during a ride |
| Walk assist | no flag in the ride file; field 8 keeps the selected assist mode. It shows as a steady 3.7 to 3.9 km/h with motor power and torque, a cadence of about 10 and no rider power or torque. With the wheel off the ground the motor power is 2 to 3 W. Motor power without rider power alone is not enough: it also occurs at higher speeds while the gear changes. Not known for the live data |
| `57/81 [13]` | Avinox Ride asks for it about once a second; the answer is four zero bytes, also while pedalling |
| `57/03` | Avinox Ride can read assist mode, speed, power, cadence, torque, ride time, ride distance, total distance and gear from it; never seen |
| `57/07 [32]` | Avinox Ride asks for it repeatedly; contains a number that was lower in a later reading |
| `57/07 [35]` | bytes 7 and 8 belong to wireless shifters 1 (left) and 2 (right): 255 while not connected, 0 while connected. |
| Battery level of the wireless shifters | the bike's screen shows it under Accessories. Not in any message seen between Avinox Ride and the bike, nor in the drive unit's answers to `57/07 [00]` to `[5f]` |
| `57/90`, rest of `57/07` | Avinox Ride asks for most of these repeatedly; the answers look like settings |
| `FFF3` | second notify characteristic; sent nothing when turned on |
| `00/4f`, `00/01` | `00/01` contains version text |

### Settings not matched to a message

The bike's screen, its manual or the Avinox Ride app has these settings and
states. For none of them is it known which message or value carries it. The first
column is the name the bike or the manual uses.

"Not in the answers" means that changing it on the bike's screen changes nothing
in the live status `57/09` and in the answers to `57/07 [00]` to `[5f]`, the
features listed by `57/90 [00]` except `[02]`, `57/05`, `57/81`, `57/23`, `57/32` and `57/71`.

| Setting or state | What it is | |
|------------------|------------|---|
| Speed Limit | 16, 20 or 28 mph on a US bike | not in the answers |
| Mute | sound of the display | not in the answers |
| Screen off, Auto Off | time until the display or the bike turns off | |
| Maintenance Mode | on or off | |
| Calibration | in the General menu | |
| SmoothShift | shifting without pedaling, with a compatible electronic derailleur | not in the answers |
| Automatic shifting | with a compatible electronic derailleur | |
| Gear Shifting Suggestions | on or off | not in the answers |
| Quick Start | faster assistance when starting to pedal | not in the answers |
| Freehub Pre-Engagement | on or off | not in the answers |
| Chain Protection | less assistance during a shift | not in the answers |
| Extreme Attitude Protection | stops the motor when the bike leans or tilts more than 45° | |
| Walk mode | also with hold on slopes | |
| Boost | on or off, duration, Boost Local Enhancement | |
| Assist mode parameters | the settings of a mode, such as assistance and maximum torque | |
| Real-Time Tune | changes the assistance of the current mode from the wireless shifter | |
| Customize Controls | functions of the shifter buttons | |
| Recording mode | automatic or manual, auto-pause | |
| Lights | on or off; front light automatic | not in the answers |
| Bike Protection | password, phone as key, movement alerts | |
| Second battery | charge, charge limit, Auto Switch | |
| Navigation | route on the display, turn alarm | |
| Wheel size, chainring and cassette | set in the app | |

## 7. Other ways to get the data

| Route | Result |
|-------|--------|
| Avinox Ride's files on the phone | same ride files, plus rides merged in the app, but Android blocks other apps from the folder |
| Avinox cloud | requests need a key from inside the app; not used |
| Avinox Ride's logs | encrypted |
| Export from Avinox Ride | none; it syncs to Strava and Komoot |
| [EU Data Act request](https://www.avinox-ebike.com/terms/eu-data-act) | one-off export from Avinox |

## 8. Credits

The ride file parser builds on
[`lucad87/avinox-setup-app`](https://github.com/lucad87/avinox-setup-app) (MIT),
which credits the "Avinox Ride Explorer" community for the field numbers. The
field meanings were checked against Strava exports and are not official.
