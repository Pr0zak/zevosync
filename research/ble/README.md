# BLE capture — reading the phone ↔ bike traffic

How the Avinox Ride app's Bluetooth traffic with the bike was captured and
decoded. It turned out readable (plain DJI DUML); the results are in
`docs/FINDINGS.md` §1–3 and the app's Bluetooth client is built on them.

Method: Android's own **Bluetooth HCI snoop log**. It records every HCI packet
on the phone, so it needs no root, no changes to the Avinox app, and Play
Protect is not involved. It records *above* the Bluetooth link-layer
encryption, so bonding/pairing does not hide anything — only encryption done
by the app itself would.

## 1. Capture (~30 min, bike powered on, phone next to it)

1. Developer options → **Enable Bluetooth HCI snoop log** → **Enabled**
   (not "Filtered" — filtered mode truncates payloads).
2. Turn Bluetooth **off and on** (the log only starts on a Bluetooth restart).
3. Open **Avinox Ride** and note the clock time of each step:

   | # | Action | Time |
   |---|--------|------|
   | 1 | Avinox Ride open, bike connects | |
   | 2 | Open the live status / battery screen, leave it ~1 min | |
   | 3 | Change assist level up 3 times, ~10 s apart, on the bike | |
   | 4 | Change assist level down 3 times, ~10 s apart | |
   | 5 | Turn the bike's lights on, then off (if the app shows it) | |
   | 6 | Plug in the charger, wait ~1 min, unplug (if handy) | |
   | 7 | Note the battery % and odometer the app shows | |
   | 8 | Close Avinox Ride | |

   Do **not** unpair the bike or re-pair it during this.
4. Leave the snoop log on until the pull below is done, then set it back to
   **Disabled** (it logs all Bluetooth, including the watch and earbuds).

## 2. Pull

```bash
# once per machine: Wireless debugging -> Pair device with pairing code
adb pair <ip>:<pairing-port> <code>
research/ble/pull.sh [<ip>:<port>]   # port from the Wireless debugging screen
```

`pull.sh` takes a bug report, extracts only `btsnoop_hci.log*` into
`data/ble/<stamp>/` (git-ignored, mode 700) and deletes the bug report.

## 3. Decode

```bash
python3 research/ble/btsnoop_att.py data/ble/<stamp>/btsnoop_hci.log --tz Europe/Amsterdam > timeline.txt
python3 research/ble/btsnoop_att.py data/ble/<stamp>/btsnoop_hci.log --summary
```

Lines up every write / notification with the action times above. What to look
for:

- **Readable:** battery % and odometer from step 7 appear as plain integers
  (e.g. 14 % = `0e`; odometer as 0.1 km or m, little-endian), the assist level
  steps show as a single byte changing in steps 3–4, packets have a stable
  header (fixed first bytes, a length, a sequence counter, a CRC).
- **Encrypted:** after a key exchange on connect (two ~64-byte public keys —
  the app ships NIST P-256 constants), every payload looks random: no fixed
  header, values of the same kind never repeat, and the H figure is near the
  maximum for its length (random data reads about 4.2 at 20 bytes, 5.1 at 40,
  7.2 at 244).
- SMP lines (`PAIRING_*`) are the normal Bluetooth pairing, not the app's
  handshake; they only appear if the bike re-pairs.

## 4. Then

- Readable → write down the frame format in `docs/FINDINGS.md` §3 and build a
  reader (Raspberry Pi or ESP32 where the bike is parked). Check first whether
  the bike accepts a second central while Avinox Ride is connected.
- Encrypted → record it in `docs/FINDINGS.md` §3 and park; the remaining
  routes are a live hook (root or a repackaged app) or the cloud API.
