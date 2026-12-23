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
| Temperature | yes (drive unit and battery) | yes |
| Charging, and time left to the max charge | yes | no |
| Ride being recorded | yes | no |
| Speed, cadence, gear | yes, once turned on (`57/84`) | yes |
| Rider and motor power, torque | yes, once turned on (`57/84`) | yes |
| Distance, altitude, gradient, odometer | not found | yes |
| Heart rate, rider energy | not found | yes |

- "Live" is what the bike sends to ZevoSync about once a second without being
  asked, except `57/84`, which is off until a setting turns it on. ZevoSync turns
  it on while its Live ride screen is open. "Not found" means no live message is
  known to contain it.
- The bike does not report a charger that is connected but not charging.
- The bike records each ride itself. The file can be downloaded once the ride
  has ended.

## 1. Connecting

| Item | Value |
|------|-------|
| Service | `0000FFF0-0000-1000-8000-00805F9B34FB` |
| Phone → bike | `FFF5` (write) |
| Bike → phone | `FFF4` (notify) |
| Protocol | DJI DUML, not encrypted by the app |
| Pairing | Uses the phone's existing bond with the bike. No other sign-in |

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
| 47–50 | drive unit temperature, °C (f32) |
| 51–54 | battery temperature, °C (f32) |
| 57 | assist mode: 0 Off, 1 Eco, 2 Trail, 3 Turbo, 4 Auto, 5 Boost |
| 58–59 | seconds left to the max charge (u16). 0 when not charging, never below 60 while charging |
| 61 | ride recording: 0 no, 1 or 3 yes |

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

### Other messages

| Message | Meaning |
|---------|---------|
| `57/0b` | charging data: all 0 when not charging, byte 6 is 1 while charging. Other bytes unknown |
| `57/23` | sent when something changes; byte 4 switches between 0 and 1, meaning unknown |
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

Ride times come from the bike's own clock, which can be wrong. Avinox Ride sets
it on each connection (`00/4a`); ZevoSync does not.

Avinox Ride also sends the account e-mail in plain text (`07/45`). Do not
publish captures of its traffic.

## 4. Ride file

A 251-byte header, then about one sample per second. All little-endian.

### Header

| Offset | Type | Meaning |
|--------|------|---------|
| 0x00 | u32 | always `0xA5A5A5A5` |
| 0x06 | u32 | ride number |
| 0x0A | u32 | start (Unix time) |
| 0x0E | u32 | end (Unix time) |
| 0x16 | f32 | total ascent, m |
| 0x1A | f32 | total descent, m |
| 0x6E | 18 bytes | drive unit serial (text) |

### Samples

Each sample is `0x02EB` (u16), the message length (u16), a protobuf message and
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
| 41 | temperature, °C; −99900 means none | 100 |
| 42 | pressure | 100 |
| 51 | heart rate | |
| 52 | rider energy, kJ | 1000 |
| 71 | battery % | |
| 72 | time (Unix time) | |
| 73 | odometer, km | 1000 |
| 75 | event | |

Read latitude and longitude as 64-bit integers first. A JavaScript Number loses
digits.

## 5. Controls

ZevoSync sends these only when the rider taps the matching button.

| Action | Message | Sent to |
|--------|---------|---------|
| Wake the drive unit | `57/0a [00]` | `0x27` |
| Power on | `57/80 [22 01 00]` | `0x05` |
| Power off | `57/80 [22 01 01]` | `0x05` |
| Read max charge | `57/07 [26]` | `0x0b` |
| Set max charge | `57/06 [26 01 <percent>]` | `0x0b` |

Max charge can be 70, 80, 95 or 100 %. The drive unit takes about 5 seconds to
answer after waking, and to go silent after power off.

## 6. Unknown

| Item | What is known |
|------|---------------|
| `57/09` byte 56 | rises when a recording starts and falls when pedalling stops; does not follow speed or power |
| `57/09` byte 60 | usually 0; 1 or 2 for a short time after power on or the end of a recording |
| `57/09` byte 61 | why it changes from 1 to 3 during a ride |
| `57/0b` bytes 1–3 | bytes 1–2 fall during charging |
| `57/81 [13]` | Avinox Ride asks for it about once a second; the answer is four zero bytes, also while pedalling |
| `57/03` | Avinox Ride can read speed, power, torque, ride time and distance from it; never seen |
| `57/07 [32]` | Avinox Ride asks for it repeatedly; contains a number that changes slowly |
| `57/90`, rest of `57/07` | Avinox Ride asks for most of these repeatedly; the answers look like settings |
| `57/23` byte 4 | possibly HR assist, not confirmed |
| `FFF3` | second notify characteristic; neither app turns it on |
| `00/4f`, `00/01` | `00/01` contains version text |

## 7. Other ways to get the data

| Route | Result |
|-------|--------|
| Avinox Ride's files on the phone | same ride files, but Android blocks other apps from the folder |
| Avinox cloud | requests need a key from inside the app; not used |
| Avinox Ride's logs | encrypted |
| Export from Avinox Ride | none; it syncs to Strava and Komoot |
| [EU Data Act request](https://www.avinox-ebike.com/terms/eu-data-act) | one-off export from Avinox |

## 8. Credits

The ride file parser builds on
[`lucad87/avinox-setup-app`](https://github.com/lucad87/avinox-setup-app) (MIT),
which credits the "Avinox Ride Explorer" community for the field numbers. The
field meanings were checked against Strava exports and are not official.
