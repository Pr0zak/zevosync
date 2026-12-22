#!/usr/bin/env python3
"""Brings the fork and shock data of the Zuspen app into web/suspension-catalog.json.

    python3 tools/import_zuspen_catalog.py ~/zuspen

Zuspen (https://github.com/Pr0zak/zuspen) is where the fork and shock data is kept; its docs/PARTS.md
has the sources. This file keeps what only makes sense for a known bike: the Amflow bikes, and the
values in KEEP for the parts they are sold with. Change part data in Zuspen, not here, then run this again.
"""
import json
import pathlib
import subprocess
import sys

OUT = pathlib.Path(__file__).resolve().parent.parent / "web" / "suspension-catalog.json"

# Kept from the file as it is, when the part has them:
# layout and air_label place the tiles on the screen; default is the setup a new phone starts with.
KEEP = ("layout", "air_label", "default")
# The Float X Factory's chart is for the Amflow frames, so Zuspen, which does not know the bike, leaves it out.
KEEP_CHART = ("fox-floatx-factory",)

NOTE = (
    "Bikes, forks and shocks the Suspension screen knows. Read by the phone app and the web dashboard. "
    "The forks and shocks come from the Zuspen app: change them there and run tools/import_zuspen_catalog.py. "
    "Click counts are clicks out from fully closed (clockwise). Sources are in docs/BIKES.md and in Zuspen's docs/PARTS.md. "
    "Per bike: shock_psi_kg (Amflow's starting shock pressure by total weight in kg; the nearest row is used), status (full or partial), "
    "missing (what is not published), fit_notes (what Amflow and owners report for a shock), fork_note (about forks with more travel than the stock one). "
    "Only for parts sold on these bikes: layout (tiles on the screen), default (dials for a new setup), and the Float X Factory's chart. "
    "Every bike here is an e-bike, so psi_ebike, ebike_psi, ebike_lbs and stock_ebike apply. "
    "Zuspen's own notes on the part data: "
)


def main() -> None:
    src = pathlib.Path(sys.argv[1]).expanduser()
    new = json.loads((src / "app/src/main/assets/suspension-catalog.json").read_text())
    old = json.loads(OUT.read_text())
    commit = subprocess.run(["git", "-C", str(src), "rev-parse", "--short", "HEAD"], capture_output=True, text=True, check=True).stdout.strip()

    out = {"version": 2, "zuspen": commit, "note": NOTE + new["note"], "bikes": old["bikes"]}
    for kind in ("forks", "shocks"):
        had = {p["id"]: p for p in old[kind]}
        gone = set(had) - {p["id"] for p in new[kind]}
        if gone:
            sys.exit(f"{kind} missing from Zuspen, and saved setups may use them: {', '.join(sorted(gone))}")
        out[kind] = []
        for part in new[kind]:
            was = had.get(part["id"], {})
            for key in KEEP + (("chart",) if part["id"] in KEEP_CHART else ()):
                if key in was:
                    part[key] = was[key]
            out[kind].append(part)
    OUT.write_text(json.dumps(out, indent=2, ensure_ascii=False) + "\n")
    print(f"Zuspen {commit}: {len(out['forks'])} forks, {len(out['shocks'])} shocks, {len(out['bikes'])} bikes")


if __name__ == "__main__":
    main()
