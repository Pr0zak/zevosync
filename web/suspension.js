/* Suspension setup for the chosen bike's fork and shock, from suspension-catalog.json.
   Loaded before app.js; uses el() and view from app.js at call time.

   The working setup (what the knobs are set to now) autosaves to /api/suspension.
   Saved profiles change only when the rider presses "Save to profile", so the page
   can show how far each knob is from the chosen profile and which way to turn it.

   Dials are drawn the way the rider sees the knob. FOX clicks are counted OUT
   (counter-clockwise) from fully closed, so the knob turns counter-clockwise as the
   click count grows: 0 sits at the clockwise end of a 270 degree sweep. */
"use strict";

const SuspDial = (() => {
  const SWEEP = 270, A0 = 135;
  /* Flat hardware colours, after the real parts (the same in both themes): fill, scale accent, rim and pointer. */
  const HUES = {
    blue: { fill: "#2f6fe0", accent: "#5b9bff" },
    red: { fill: "#d6352f", accent: "#ff6b62" },
    black: { fill: "#2a2d33", accent: "#5b9bff", edge: "#7d8590" },
    "black-rebound": { fill: "#2a2d33", accent: "#ff6b62", edge: "#7d8590" },
    "black-blue": { fill: "#2a2d33", accent: "#5b9bff", edge: "#2f6fe0" },
    "black-red": { fill: "#2a2d33", accent: "#ff6b62", edge: "#d6352f" },
    silver: { fill: "#b4bbc3", accent: "#5b9bff", edge: "#2f6fe0", mark: "#1b1e23" },
    gray: { fill: "#9299a2", accent: "#5b9bff", edge: "#525860", mark: "#1b1e23" },
  };
  const GAP = "#121418";
  let gid = 0;
  const angle = (c, max) => A0 - c * (SWEEP / max);
  const polar = (cx, cy, r, deg) => { const a = (deg - 90) * Math.PI / 180; return [cx + r * Math.cos(a), cy + r * Math.sin(a)]; };
  const f = (n) => n.toFixed(1);
  function arc(cx, cy, r, d1, d2) {
    const [x1, y1] = polar(cx, cy, r, d1), [x2, y2] = polar(cx, cy, r, d2);
    return `M${f(x1)} ${f(y1)} A${r} ${r} 0 0 ${d2 > d1 ? 1 : 0} ${f(x2)} ${f(y2)}`;
  }
  function defs(id) {
    return `<defs><marker id="ah${id}" viewBox="0 0 10 10" refX="5" refY="5" markerWidth="5" markerHeight="5" orient="auto-start-reverse"><path d="M0 0L10 5L0 10z" style="fill:var(--ink2)"/></marker></defs>`;
  }
  /* A flat knob: one solid fill and a white pointer notch from radius `from` to
     `to`, rotated to the setting so the notch points at that click's tick. */
  function knob(hue, cx, cy, r, deg, from, to, alpha = 1, w = Math.max(2, r * 0.18), fillAlpha = alpha) {
    const notch = `<rect x="${f(cx - w / 2)}" y="${f(cy - to)}" width="${f(w)}" height="${f(to - from)}" rx="${f(w / 2)}" fill="${HUES[hue].mark || "#fff"}" opacity="${alpha}"/>`;
    const ew = Math.max(1.5, r * 0.06), edge = HUES[hue].edge ? `<circle cx="${cx}" cy="${cy}" r="${f(r - ew / 2)}" fill="none" stroke="${HUES[hue].edge}" stroke-width="${f(ew)}" opacity="${fillAlpha}"/>` : "";
    return `<circle cx="${cx}" cy="${cy}" r="${f(r)}" fill="${HUES[hue].fill}" opacity="${fillAlpha}"/>${edge}<g transform="rotate(${f(deg)} ${cx} ${cy})">${notch}</g>`;
  }
  /* The fixed scale: one tick per click, 0..max, at the angle the pointer uses. */
  function bezel(cx, cy, r, max, value, profile, accent, every, nums, u, alpha = 1) {
    let s = "";
    for (let c = 0; c <= max; c++) {
      const a = angle(c, max), on = c === value;
      const [x1, y1] = polar(cx, cy, r, a), [x2, y2] = polar(cx, cy, r + (on ? 10 : 5) * u, a);
      s += `<line x1="${f(x1)}" y1="${f(y1)}" x2="${f(x2)}" y2="${f(y2)}" style="stroke:${on ? accent : "var(--mute)"}" stroke-width="${on ? 3 : 1.5}" stroke-linecap="round"/>`;
      if (nums && (c % every === 0 || c === max)) {
        const [tx, ty] = polar(cx, cy, r + 19 * u, a);
        s += `<text x="${f(tx)}" y="${f(ty + 4)}" text-anchor="middle" font-size="11" font-family="ui-monospace,monospace" style="fill:${on ? accent : "var(--ink2)"}" font-weight="${on ? 800 : 500}">${c}</text>`;
      }
    }
    if (profile != null && profile !== value) {
      const [px, py] = polar(cx, cy, r + 3 * u, angle(profile, max));
      s += `<circle cx="${f(px)}" cy="${f(py)}" r="${f(Math.max(3, 4.5 * u))}" fill="none" style="stroke:var(--ink)" stroke-width="1.6" stroke-dasharray="2.5 2"/>`;
    }
    return `<g opacity="${alpha}">${s}</g>`;
  }
  /* The inner knob's scale, printed on the ring face just outside the inner knob.
     It is static (does not turn with the ring) and drawn in white so it reads on
     the blue or red ring. */
  function innerScale(cx, cy, r, len, max, value, profile, alpha) {
    let s = "";
    for (let c = 0; c <= max; c++) {
      const a = angle(c, max), on = c === value;
      const [x1, y1] = polar(cx, cy, r, a), [x2, y2] = polar(cx, cy, r + (on ? len * 1.7 : len), a);
      s += `<line x1="${f(x1)}" y1="${f(y1)}" x2="${f(x2)}" y2="${f(y2)}" stroke="#fff" stroke-opacity="${on ? 1 : 0.7}" stroke-width="${on ? 2.4 : 1.2}" stroke-linecap="round"/>`;
    }
    if (profile != null && profile !== value) {
      const [px, py] = polar(cx, cy, r + len * 0.6, angle(profile, max));
      s += `<circle cx="${f(px)}" cy="${f(py)}" r="${f(Math.max(2.5, len * 0.75))}" fill="none" stroke="#fff" stroke-width="1.4" stroke-dasharray="2 1.6"/>`;
    }
    return `<g opacity="${alpha}">${s}</g>`;
  }
  function base(c, r) {
    return `<circle cx="${c}" cy="${c}" r="${f(r)}" style="fill:var(--panel2);stroke:var(--line)" stroke-width="1"/>`;
  }
  function arrows(id, cx, cy, r, outWord, inWord) {
    const [lx, ly] = polar(cx, cy, r + 10, -44), [rx, ry] = polar(cx, cy, r + 10, 44);
    return `<g font-size="12" font-weight="700" font-family="system-ui,sans-serif" style="fill:var(--ink2)">
      <path d="${arc(cx, cy, r, -20, -60)}" fill="none" style="stroke:var(--ink2)" stroke-width="2" marker-end="url(#ah${id})"/>
      <path d="${arc(cx, cy, r, 20, 60)}" fill="none" style="stroke:var(--ink2)" stroke-width="2" marker-end="url(#ah${id})"/>
      <text x="${f(lx)}" y="${f(ly)}" text-anchor="end">↺ ${outWord}</text><text x="${f(rx)}" y="${f(ry)}" text-anchor="start">${inWord} ↻</text></g>`;
  }
  /* o: {size, max, value, profile, hue, nums, every, arrows:[out,in]} */
  function single(o) {
    const id = ++gid, D = o.size, S = o.arrows ? D * 0.74 : D, c = D / 2, r = S * 0.27, u = S / 250;
    const h = HUES[o.hue];
    return `<svg viewBox="0 0 ${D} ${o.arrows ? D * 0.86 : D}" width="${D}" height="${o.arrows ? D * 0.86 : D}" class="susp-dial">${defs(id)}
      ${base(c, r + S * 0.025)}
      ${bezel(c, c, r + S * 0.035, o.max, o.value, o.profile, h.accent, o.every || 2, o.nums !== false, u)}
      ${knob(o.hue, c, c, r, angle(o.value, o.max), r * 0.28, r * 0.9)}
      ${o.arrows ? arrows(id, c, c, S / 2 + D * 0.03, o.arrows[0], o.arrows[1]) : ""}</svg>`;
  }
  /* o: {size, hue, innerHue, outer, outerMax, outerProfile, inner, innerMax, innerProfile, focus:"outer"|"inner", nums, arrows}
     Both scales always show: the outer ring's outside the ring, the inner knob's
     on the ring face. With a focus, the other adjuster and its scale are dimmed. */
  function pair(o) {
    const id = ++gid, D = o.size, S = o.arrows ? D * 0.74 : D, c = D / 2, R = S * 0.30, r = S * 0.16, u = S / 250;
    const ih = o.innerHue || o.hue, hole = r + S * 0.01, len = S * 0.03;
    const dimO = o.focus === "inner" ? 0.45 : 1, dimI = o.focus === "outer" ? 0.45 : 1;
    return `<svg viewBox="0 0 ${D} ${o.arrows ? D * 0.86 : D}" width="${D}" height="${o.arrows ? D * 0.86 : D}" class="susp-dial">${defs(id)}
      ${base(c, R + S * 0.025)}
      ${o.focus === "inner"
        ? bezel(c, c, R + S * 0.035, o.innerMax, o.inner, o.innerProfile, HUES[ih].accent, 4, o.nums !== false, u, 1)
        : bezel(c, c, R + S * 0.035, o.outerMax, o.outer, o.outerProfile, HUES[o.hue].accent, o.outerMax <= 8 ? 1 : 2, o.nums !== false, u, dimO)}
      ${knob(o.hue, c, c, R, angle(o.outer, o.outerMax), hole + len * 1.7 + S * 0.015, R - S * 0.012, dimO, Math.max(2, S * 0.026), o.focus === "inner" ? 0.75 : 1)}
      ${innerScale(c, c, hole + S * 0.006, len, o.innerMax, o.inner, o.innerProfile, dimI)}
      <circle cx="${c}" cy="${c}" r="${f(hole)}" fill="${GAP}"/>
      ${knob(ih, c, c, r, angle(o.inner, o.innerMax), r * 0.28, r * 0.9, dimI)}
      ${o.arrows ? arrows(id, c, c, S / 2 + D * 0.03, o.arrows[0], o.arrows[1]) : ""}</svg>`;
  }
  /* The cap over the air valve, in the part's colour, with the cross-shaped grip the makers use. */
  function airCap(size, hue) {
    const c = size / 2, r = size * 0.33, fill = HUES[hue].fill;
    const arms = (color, w) => [45, 135].map((a) => { const [x1, y1] = polar(c, c, r * 0.66, a), [x2, y2] = polar(c, c, r * 0.66, a + 180);
      return `<line x1="${f(x1)}" y1="${f(y1)}" x2="${f(x2)}" y2="${f(y2)}" style="stroke:${color}" stroke-width="${f(r * w)}" stroke-linecap="round"/>`; }).join("");
    return `<svg viewBox="0 0 ${size} ${size}" width="${size}" height="${size}" class="susp-dial">
      ${base(c, r * 1.18)}<circle cx="${c}" cy="${c}" r="${f(r)}" fill="${fill}"/>
      ${arms(`color-mix(in srgb, ${fill} 65%, #000)`, 0.5)}${arms(`color-mix(in srgb, ${fill} 84%, #fff)`, 0.36)}</svg>`;
  }
  /* Drag around the dial like turning the knob: clockwise = clicks in. */
  function turnable(node, max, get, set0) {
    const step = SWEEP / max;
    node.style.touchAction = "none";
    // A slider for keyboards and screen readers: arrow keys turn one click
    // (up/right = one click out, softer), Home/End go to the stops.
    const sync = () => {
      node.setAttribute("aria-valuenow", get());
      node.setAttribute("aria-valuetext", `${get()} clicks out`);
    };
    const set = (v) => { set0(v); sync(); };
    node.setAttribute("role", "slider");
    node.setAttribute("tabindex", "0");
    node.setAttribute("aria-valuemin", "0");
    node.setAttribute("aria-valuemax", String(max));
    sync();
    node.addEventListener("keydown", (e) => {
      const v = get();
      const next = { ArrowUp: v + 1, ArrowRight: v + 1, ArrowDown: v - 1, ArrowLeft: v - 1, Home: 0, End: max }[e.key];
      if (next == null) return;
      e.preventDefault();
      const c = Math.max(0, Math.min(max, next));
      if (c !== v) set(c);
    });
    node.addEventListener("pointerdown", (e) => {
      const b = node.getBoundingClientRect(), cx = b.left + b.width / 2, cy = b.top + b.height / 2;
      const ang = (ev) => Math.atan2(ev.clientX - cx, cy - ev.clientY) * 180 / Math.PI;
      if (Math.hypot(e.clientX - cx, e.clientY - cy) < b.width * 0.12) return;
      const start = get(); let last = ang(e), acc = 0;
      node.setPointerCapture(e.pointerId);
      const move = (ev) => {
        const now = ang(ev); let d = now - last;
        if (d > 180) d -= 360; if (d < -180) d += 360;
        acc += d; last = now;
        const v = Math.max(0, Math.min(max, start - Math.round(acc / step)));
        if (v !== get()) set(v);
      };
      const up = () => { node.removeEventListener("pointermove", move); node.removeEventListener("pointerup", up); node.removeEventListener("pointercancel", up); };
      node.addEventListener("pointermove", move); node.addEventListener("pointerup", up); node.addEventListener("pointercancel", up);
    });
  }
  return { single, pair, airCap, turnable };
})();

/* The bikes, forks and shocks come from suspension-catalog.json (the phone app reads
   the same file). suspUseKit() fills the tables below for one bike. */
let SUSP_CAT = null;   // the whole catalog
let SUSP_KIT = null;   // { bike, fork, shock } for the bike in the setup
let SUSP_ADJ = {};     // "fork_hsc" -> { side, key, short, name, part, max, hue, out, in, partner, start, where, what }
/* Sag: the rider measures how far the O-ring moved while sitting on the bike in
   riding position. Air springs sag roughly in inverse proportion to pressure, so
   scaling the pressure by measured/target estimates the fix. Air springs ramp up
   through the stroke, so that overshoots: the suggestion goes half way and rounds
   to the pump step. It is a first guess: measure again after each change. */
let SUSP_SAG = {};     // side -> { label, stroke, target, step, lo, hi, mmStep, what, how }

/* Fork travels offered for these bikes, in mm (same as the phone). */
const suspTravels = (fork) => fork.sizes.filter((mm) => mm >= 150 && mm <= 180);
/* The parts a rider can pick: the bike's own first, then those made in its size. */
function suspPartsFor(bike, side) {
  const all = SUSP_CAT[side === "fork" ? "forks" : "shocks"], stock = bike[side], stroke = suspStroke(bike);
  return [...all.filter((p) => p.id === stock), ...all.filter((p) => p.id !== stock && (side === "fork" ? suspTravels(p).length : p.sizes.includes(stroke)))];
}
const suspStroke = (bike) => parseFloat(bike.shock_size.split("×")[1]);
/* Black rebound dials get a red scale, so they are told apart from compression. */
const suspHue = (a) => (a.hue || "black") === "black" && a.out === "faster" ? "black-rebound" : a.hue || "black";

/* The bike, with a fitted fork or shock in place of the stock one when the setup names it. A fitted fork is at
   `travel` mm when it comes in that travel, else at the catalog's, or 160, or the first one offered. */
function suspUseKit(bikeId, forkId, shockId, travel) {
  const bike = SUSP_CAT.bikes.find((b) => b.id === bikeId) || SUSP_CAT.bikes[0];
  let fork = SUSP_CAT.forks.find((f) => f.id === forkId) || SUSP_CAT.forks.find((f) => f.id === bike.fork);
  let shock = SUSP_CAT.shocks.find((x) => x.id === shockId) || SUSP_CAT.shocks.find((x) => x.id === bike.shock);
  if (fork.id !== bike.fork) {
    const t = suspTravels(fork), mm = [travel, fork.sizes[0], 160, t[0]].find((x) => t.includes(x));
    if (mm) fork = { ...fork, travel_mm: mm, sag: { ...fork.sag, stroke_mm: mm } };
  }
  shock = { ...shock, sag: { ...shock.sag, stroke_mm: suspStroke(bike) } };
  SUSP_KIT = { bike, fork, shock };
  SUSP_ADJ = {};
  for (const [side, part] of [["fork", fork], ["shock", shock]]) {
    for (const a of part.adjusters) {
      SUSP_ADJ[`${side}_${a.id}`] = { side, key: a.id, short: a.short, name: a.name || a.short, part: a.tool || a.part || "knob", outer: (a.part || "").startsWith("outer"), max: a.max ?? null,
        hue: suspHue(a), out: a.out, in: a.in, partner: a.partner ? `${side}_${a.partner}` : null, start: a.start ?? null, where: a.where || "", what: a.what || "" };
    }
    const g = part.sag;
    SUSP_SAG[side] = { label: side === "fork" ? "Fork" : "Shock", stroke: g.stroke_mm, target: g.target_pct, step: g.psi_step, lo: g.psi_lo,
      hi: g.psi_hi_long && g.stroke_mm >= g.psi_hi_long.from_mm ? g.psi_hi_long.psi : g.psi_hi, mmStep: g.mm_step, what: g.what, how: g.how };
  }
}

/* The dial a partner sits round, when one is inside the other: [outer, inner] ids, else null. */
function suspConcentric(id) {
  const two = SUSP_ADJ[id].partner;
  if (!two) return null;
  return SUSP_ADJ[id].outer ? [id, two] : SUSP_ADJ[two].outer ? [two, id] : null;
}

/* Volume spacers or tokens: whole numbers, shown divided by the scale; not set when absent. Same rules as the phone. */
const suspSpacerRow = (side) => (suspPart(side).spacers?.rows || []).find((r) => r.mm === SUSP_SAG[side].stroke) || null;
const suspSpacers = (o, side) => o[side].spacers ?? -1;
const suspSpNum = (sp, v) => v < 0 ? "—" : String(v / (sp.scale || 1));
const suspSpText = (sp, v) => suspSpNum(sp, v) + (sp.unit && v >= 0 ? ` ${sp.unit}` : "");
const suspSpName = (sp) => sp.name.startsWith("Bottomless") ? sp.name : sp.name[0].toLowerCase() + sp.name.slice(1);
const suspSpBrief = (sp) => sp.position ? "Position" : sp.name.startsWith("Bottomless") ? "Tokens" : sp.name === "Volume spacer" ? "Spacer" : "Spacers";
/* The highest pressure the maker allows with the spacers fitted. */
function suspMaxPsi(side, spacers) {
  const low = suspPart(side).spacers?.psi_hi;
  return low && spacers >= low.from ? Math.min(SUSP_SAG[side].hi, low.psi) : SUSP_SAG[side].hi;
}
/* Keeps a setup's spacers and pressures inside what the maker allows at this size. */
function suspWithinLimits(o) {
  for (const side of ["fork", "shock"]) {
    const row = suspSpacerRow(side), n = suspSpacers(o, side);
    if (!row || n < 0) delete o[side].spacers; else o[side].spacers = Math.min(n, row.max);
    for (const id of suspIds(side)) { const k = SUSP_ADJ[id].key; if (o[side][k] > (SUSP_ADJ[id].max ?? 99)) o[side][k] = SUSP_ADJ[id].max ?? 99; }
    o[side].psi = Math.max(SUSP_SAG[side].lo, Math.min(suspMaxPsi(side, suspSpacers(o, side)), o[side].psi));
  }
  return o;
}
const suspSetSpacers = (o, side, n) => { o[side].spacers = Math.max(0, n); suspWithinLimits(o); };

/* Where a bike-and-parts setup is kept among the others: the bike id, plus the parts when one is swapped (same as the phone). */
const suspKitKey = (k = SUSP_KIT) => k.fork.id === k.bike.fork && k.shock.id === k.bike.shock ? k.bike.id : `${k.bike.id}|${k.fork.id}|${k.shock.id}`;

/* The profiles a new setup starts with (same as the phone): three for the PL Carbon Pro's own parts, else one. */
function suspDefaultProfiles(d) {
  const base = { weight_lbs: d.weight_lbs, style: d.style, wheel: d.wheel, fork: { ...d.fork }, shock: { ...d.shock } };
  if (SUSP_KIT.fork.id !== "fox36-factory-gripx2" || SUSP_KIT.shock.id !== "fox-floatx-factory") return [{ name: "Standard", ...base }];
  const fox = (name, style, fp, hsc, lsc, hsr, lsr, sp, slsc, slsr) => ({ ...base, name, style,
    fork: { ...base.fork, psi: fp, hsc, lsc, hsr, lsr }, shock: { ...base.shock, psi: sp, lsc: slsc, lsr: slsr } });
  return [{ name: "Standard Trail (29\")", ...base }, fox("Whistler Bike Park", "park", 101, 3, 7, 3, 5, 210, 3, 5), fox("Wet Roots & Mud", "plush", 90, 6, 12, 5, 7, 187, 7, 7)];
}

/* Switches to another bike, or a fork or shock fitted: this setup is kept, and the other one comes back as it was,
   or starts from the suggested start for the rider. Same rules as the phone. */
function suspPickKit(bikeId, forkId, shockId, travel) {
  const oldKit = SUSP_KIT, oldKey = suspKitKey();
  // An Ask AI answer names the old parts' dials; it does not carry over.
  suspAi.answer = null; suspAi.error = "";
  const others = { ...(suspState.other_bikes || {}) };
  const cur = { ...suspState }; delete cur.other_bikes;
  others[oldKey] = cur;
  suspUseKit(bikeId, forkId, shockId, travel);
  const key = suspKitKey(), saved = others[key];
  delete others[key];
  if (saved) {
    suspState = { ...saved };
    suspUseKit(bikeId, forkId, shockId, saved.fork_travel_mm);
  } else {
    const sameBike = SUSP_KIT.bike.id === oldKit.bike.id;
    const wheel = sameBike && SUSP_KIT.bike.wheels.includes(cur.wheel) ? cur.wheel : SUSP_KIT.bike.wheels[0];
    const base = calculateSuspBaseline(cur.weight_lbs, cur.style, wheel, null);
    // A fork or shock swapped on the same bike: the other part keeps its settings.
    for (const side of ["fork", "shock"]) if (sameBike && SUSP_KIT[side].id === oldKit[side].id) base[side] = { ...cur[side] };
    suspWithinLimits(base);
    suspState = { weight_lbs: cur.weight_lbs, style: cur.style, wheel, fork: base.fork, shock: base.shock, sag: {}, active_profile: "custom", profiles: [] };
  }
  suspState.bike = SUSP_KIT.bike.id;
  if (SUSP_KIT.fork.id !== SUSP_KIT.bike.fork) { suspState.fork_part = SUSP_KIT.fork.id; suspState.fork_travel_mm = SUSP_SAG.fork.stroke; } else { delete suspState.fork_part; delete suspState.fork_travel_mm; }
  if (SUSP_KIT.shock.id !== SUSP_KIT.bike.shock) suspState.shock_part = SUSP_KIT.shock.id; else delete suspState.shock_part;
  suspState.other_bikes = others;
  const d = suspDefault();
  suspFill(suspState, d);
  if (!suspState.profiles || !suspState.profiles.length) suspState.profiles = suspDefaultProfiles(d);
  suspState.profiles.forEach((p) => suspFill(p, d));
  // Same rule as on load: no saved choice means the first profile; the old "Working Setup" means none.
  if (!suspState.active_profile) suspState.active_profile = suspState.profiles[0]?.name || "custom";
  else if (suspState.active_profile === "Working Setup") suspState.active_profile = "custom";
  saveSuspensionData(); renderSuspensionBody();
}

/* The same fork at another travel: one still at its starting values moves to the ones for the new travel; one the
   rider has changed stays. Same rule as the phone. */
function suspResize(mm) {
  const s = suspState, was = calculateSuspBaseline(s.weight_lbs, s.style, s.wheel, s);
  const untouched = s.fork.psi === was.fork.psi && suspIds("fork").every((id) => suspGet(s, id) === suspGet(was, id));
  suspUseKit(s.bike, s.fork_part, s.shock_part, mm);
  s.fork_travel_mm = SUSP_SAG.fork.stroke;
  if (untouched) {
    const to = calculateSuspBaseline(s.weight_lbs, s.style, s.wheel, s);
    s.fork.psi = to.fork.psi;
    for (const id of suspIds("fork")) s.fork[SUSP_ADJ[id].key] = to.fork[SUSP_ADJ[id].key];
  }
  suspWithinLimits(s);
  s.profiles.forEach(suspWithinLimits);
  saveSuspensionData(); renderSuspensionBody();
}

const suspPart = (side) => SUSP_KIT[side];
const suspIds = (side) => Object.keys(SUSP_ADJ).filter((id) => SUSP_ADJ[id].side === side);
const suspOf = (id) => SUSP_ADJ[id].max != null ? `/${SUSP_ADJ[id].max}` : "";
const suspClamp = (id, v) => Math.max(0, Math.min(SUSP_ADJ[id].max ?? 99, v));
/* "5/10/4/6": one part's dials in catalog order. */
const suspShow = (v) => v == null || v < 0 ? "—" : String(v);
const suspDials = (o, side) => suspIds(side).map((id) => suspShow(o[side][SUSP_ADJ[id].key])).join("/");

function suspChartRow(part, w) {
  const c = part.chart || [];
  if (!c.length) return null;
  return c.find((r) => w >= r.min && w < r.max) || (w < c[0].min ? c[0] : c[c.length - 1]);
}

/* Starting values as straight lines over rider weight, for the fork travel nearest to this one; every bike here is
   an e-bike, so what the maker adds for one is added. */
function suspAtWeight(part, side, weight) {
  const near = (l) => l.travels?.length ? Math.min(...l.travels.map((t) => Math.abs(t - SUSP_SAG[side].stroke))) : 0;
  const best = (part.by_weight || []).reduce((b, l) => !b || near(l) < near(b) ? l : b, null), out = {};
  if (!best) return out;
  const w = weight + (best.ebike_lbs || 0);
  for (const [k, line] of Object.entries(best.lines)) {
    const last = line[line.length - 1];
    let v;
    if (w <= line[0][0]) v = line[0][1];
    else if (w >= last[0]) v = last[1];
    else {
      const i = line.findLastIndex((p) => p[0] <= w), [w0, v0] = line[i], [w1, v1] = line[i + 1];
      v = v0 + (v1 - v0) * (w - w0) / (w1 - w0);
    }
    out[k] = Math.round(v) + (k === "psi" ? best.ebike_psi || 0 : 0);
  }
  return out;
}

/* Clicks to turn, held to one on a dial with so few that each is a large step (RockShox's five positions). */
const suspTurnBy = (id, n) => (SUSP_ADJ[id].max ?? 99) <= 4 ? Math.max(-1, Math.min(1, n)) : n;

/* Starting point from rider weight, riding style and wheel setup (same rule as the phone): each part's chart, its
   lines by weight, the maker's starting clicks, the catalog default, then the style's offsets. */
function calculateSuspBaseline(weight, style, wheel, current) {
  const out = {}, own = new Set();
  for (const side of ["fork", "shock"]) {
    const part = suspPart(side), row = suspChartRow(part, weight), lines = suspAtWeight(part, side, weight), d = part.default || {}, table = SUSP_KIT.bike.shock_psi_kg || [];
    let psi;
    if (side === "shock" && table.length) {
      const kg = weight / 2.20462;
      psi = table.reduce((b, r) => Math.abs(r[0] - kg) < Math.abs(b[0] - kg) ? r : b)[1];
    } else psi = row?.psi_ebike ?? row?.psi ?? lines.psi ?? (part.psi_rule === "weight" ? weight : null) ?? d.psi ?? current?.[side]?.psi ?? SUSP_SAG[side].lo;
    const byPsi = (part.rebound_by_psi || []).find((r) => psi >= r.lo && psi < r.hi);
    const o = { psi };
    for (const id of suspIds(side)) {
      const a = SUSP_ADJ[id];
      const v = row?.[a.key] ?? lines[a.key] ?? byPsi?.[a.key] ?? a.start ?? d[a.key];
      // A dial with only the rider's own value: a riding style would move it again each time it is applied.
      if (v == null) own.add(id);
      o[a.key] = v ?? current?.[side]?.[a.key] ?? -1;
    }
    if (current?.[side]?.spacers >= 0) o.spacers = current[side].spacers;
    out[side] = o;
  }
  const bump = (side, key, n) => { const id = `${side}_${key}`; if (SUSP_ADJ[id] && !own.has(id) && out[side][key] >= 0) out[side][key] = suspClamp(id, out[side][key] + suspTurnBy(id, n)); };
  if (wheel === "mullet" && SUSP_KIT.bike.wheels[0] !== "mullet") out.shock.psi += 5;
  if (style === "plush") { out.fork.psi -= 4; out.shock.psi -= 8; bump("fork", "lsc", 2); bump("fork", "hsc", 1); bump("shock", "lsc", 2); }
  else if (style === "enduro") { out.fork.psi += 4; out.shock.psi += 8; bump("fork", "lsc", -2); bump("fork", "hsc", -1); bump("shock", "lsc", -2); }
  else if (style === "park") { out.fork.psi += 7; out.shock.psi += 15; bump("fork", "lsc", -3); bump("fork", "hsc", -2); bump("fork", "hsr", -1); bump("shock", "lsr", -1); }
  for (const side of ["fork", "shock"]) if (suspPart(side).lever) out[side].lever = suspPart(side).lever.positions[0];
  return suspWithinLimits(out);
}

/* Diagnose: each fix turns dials by role or changes the volume spacers; a symptom is hidden when the bike has neither. */
const suspTurn = ([side, key, n]) => {
  const id = `${side}_${key}`, a = SUSP_ADJ[id], k = Math.abs(suspTurnBy(id, n));
  return `the ${side}'s ${a.name} ${k} ${k === 1 ? "click" : "clicks"} ${n < 0 ? `clockwise (${a.in})` : `counter-clockwise (${a.out})`}`;
};
const SUSP_SYMPTOM_DEFS = [
  { name: "Fork dives under braking or in steep berms", summary: "The fork has too little compression support.", steps: [["fork", "lsc", -2]],
    text: (t) => `Turn ${t[0]}. It props the front up under braking${SUSP_ADJ.fork_hsc ? " without making square-edge hits harsh." : ", and hits feel firmer too."}` },
  { name: "Harsh hands and arm pump in rock gardens", summary: "High-speed compression is too firm and spikes on sharp edges.", steps: [["fork", "hsc", 2]],
    text: (t) => `Turn ${t[0]}. Also check the front tire is at 21–24 psi.` },
  { name: "Rear kicks up on jumps", summary: "Shock rebound is too fast and kicks the rear up when unweighting.", steps: [["shock", "lsr", -2]],
    text: (t) => `Turn ${t[0]}.` },
  { name: "Rear packs down and gets harsh over repeated bumps", summary: "Rebound is too slow, so the shock cannot recover before the next hit.", steps: [["shock", "lsr", 2]],
    text: (t) => `Turn ${t[0]}.` },
  { name: "Fork bottoms out too easily", summary: "Not enough support at the end of the fork's travel.", steps: [["fork", "hsc", -1]], spacer: ["fork", true],
    text: (t) => `Turn ${t[0]}.` },
  { name: "Shock bottoms out too easily", summary: "Not enough support at the end of the shock's stroke.", steps: [["shock", "hsc", -1]], spacer: ["shock", true],
    text: (t) => `Turn ${t[0]}.` },
  { name: "Fork never uses all its travel", summary: "The fork gets too firm near the end of its travel.", steps: [], spacer: ["fork", false] },
  { name: "Shock never uses all its stroke", summary: "The shock gets too firm near the end of its stroke.", steps: [], spacer: ["shock", false] },
  { name: "Rear tire skips and loses grip on loose climbs", summary: "The rear is too stiff to follow loose rock and roots.", steps: [["shock", "lsr", 1], ["shock", "lsc", 1]],
    text: (t) => `Turn ${t[0]} and ${t[1]}, so the tire can trace the ground under motor torque.` },
  { name: "Front wanders or lifts on steep climbs (120 Nm boost)", summary: "Motor torque squats the rear suspension.", steps: [["shock", "lsc", -2]],
    text: (t) => `Turn ${t[0]} to hold the seat angle without losing grip.` },
];
/* The spacer count to go to, or null when it is not known or already at its limit. */
function suspSpacersTo(s, [side, up]) {
  const now = suspSpacers(s, side), change = suspPart(side).spacers.change || 1;
  if (now < 0) return null;
  const to = Math.max(0, Math.min(suspSpacerRow(side).max, up ? now + change : now - change));
  return to === now ? null : to;
}
function suspSpacerText(s, [side, up], also) {
  const sp = suspPart(side).spacers, name = suspSpName(sp), now = suspSpacers(s, side), to = suspSpacersTo(s, [side, up]), row = suspSpacerRow(side);
  const many = sp.name.endsWith("s"), is = many ? "are" : "is";
  if (to != null) return `If sag is right, ${sp.position ? "moving the token" : `changing the ${name}`} from ${suspSpNum(sp, now)} to ${suspSpText(sp, to)}${up ? ` (maximum ${suspSpText(sp, row.max)})` : ""} ${also}helps.`;
  if (now >= 0) return up ? `The ${name} ${is} already at the maximum, ${suspSpText(sp, now)}.` : `The ${name} ${is} already at 0.`;
  const what = sp.position ? (up ? "a higher token position" : "a lower token position") : many ? `${up ? "more" : "fewer"} ${name}` : `a ${up ? "larger" : "smaller"} ${name}`;
  return `If sag is right, ${what} ${also}${many ? "help" : "helps"}. The ${side}'s ${name} ${is} not set in the app.`;
}
function suspSymptoms(s) {
  return SUSP_SYMPTOM_DEFS.map((d) => {
    const dials = d.steps.length > 0 && d.steps.every(([side, key]) => SUSP_ADJ[`${side}_${key}`] && s[side][key] >= 0);
    const spacer = d.spacer && suspSpacerRow(d.spacer[0]) ? d.spacer : null;
    if (!dials && !spacer) return null;
    const fixes = [];
    if (dials) fixes.push({
      action: d.steps.map(([side, key, n]) => { const id = `${side}_${key}`, a = SUSP_ADJ[id], k = Math.abs(suspTurnBy(id, n)); return `${side === "fork" ? "Fork" : "Shock"} ${a.short} ${k} ${k === 1 ? "click" : "clicks"} ${n < 0 ? a.in : a.out}`; }).join(", "),
      apply: (o) => { for (const [side, key, n] of d.steps) { const id = `${side}_${key}`; if (o[side][key] >= 0) o[side][key] = suspClamp(id, o[side][key] + suspTurnBy(id, n)); } },
    });
    const to = spacer ? suspSpacersTo(s, spacer) : null;
    if (to != null) {
      const side = spacer[0], sp = suspPart(side).spacers;
      fixes.push({ action: `${side === "fork" ? "Fork" : "Shock"} ${suspSpName(sp)} ${suspSpNum(sp, suspSpacers(s, side))} → ${suspSpText(sp, to)}`, apply: (o) => suspSetSpacers(o, side, to) });
    }
    return { name: d.name, summary: d.summary, fixes,
      remedy: [dials ? d.text(d.steps.map(suspTurn)) : null, spacer ? suspSpacerText(s, spacer, dials ? "also " : "") : null].filter(Boolean).join(" ") };
  }).filter(Boolean);
}

/* The tiles for one part: the catalog's layout, or one made from its adjusters (same rule as the phone). */
function suspLayout(side) {
  const part = suspPart(side);
  if (part.layout && part.layout.length) return part.layout.map((r) => ({ note: r.note || null, tiles: r.tiles.map((t) => ({ ...t, of: [].concat(t.of || []) })) }));
  const tiles = [{ type: "air", of: [], label: side === "fork" ? (part.air_label || "Air") : "Air" }], seen = new Set(), singles = [];
  for (const a of part.adjusters) {
    if (seen.has(a.id)) continue;
    seen.add(a.id);
    // Two dials that are not one inside the other are drawn side by side.
    if (a.partner && suspConcentric(`${side}_${a.id}`)) { seen.add(a.partner); tiles.push({ type: "pair", of: [a.id], label: a.out === "faster" ? "Rebound" : "Compression" }); }
    else singles.push(a.id);
  }
  // Compression and rebound in tiles of their own when there are more than two; else side by side.
  const faster = (k) => SUSP_ADJ[`${side}_${k}`].out === "faster", chunk = (l) => l.length ? [l.slice(0, 2), ...chunk(l.slice(2))] : [];
  const groups = singles.length > 2 ? [...chunk(singles.filter((k) => !faster(k))), ...chunk(singles.filter(faster))] : chunk(singles);
  for (const of of groups) tiles.push({ type: "dials", of, label: of.every(faster) ? "Rebound" : of.some(faster) ? "Dials" : "Compression" });
  if (tiles.length % 2 === 1 && tiles.some((t) => t.type === "pair")) tiles.push({ type: "legend", of: [], label: "" });
  const rows = [];
  for (let i = 0; i < tiles.length; i += 2) rows.push({ note: null, tiles: tiles.slice(i, i + 2) });
  return rows;
}

function suspSagRead(s, side) {
  const c = SUSP_SAG[side], r = (s.sag || {})[side];
  if (!r || !(r.mm > 0)) return null;
  const pct = 100 * r.mm / c.stroke;
  const stale = r.psi != null && r.psi !== s[side].psi;
  const ok = Math.abs(pct - c.target) <= 1.5;
  const base = r.psi ?? s[side].psi;
  let psi = Math.round((base + (base * pct / c.target - base) / 2) / c.step) * c.step;
  psi = Math.max(c.lo, Math.min(suspMaxPsi(side, suspSpacers(s, side)), psi));
  return { mm: r.mm, pct, stale, ok, suggest: psi, at: r.at, measuredPsi: base };
}

/* "2 clicks clockwise (firmer)" / "add 6 psi" for a change from -> to. */
function suspTurnWords(setting, from, to) {
  const d = to - from;
  if (setting.endsWith("psi")) return d > 0 ? `add ${d} psi` : `let out ${-d} psi`;
  const a = SUSP_ADJ[setting], n = Math.abs(d), w = n === 1 ? "click" : "clicks";
  if (!a) return "";
  return d < 0 ? `${n} ${w} clockwise (${a.in})` : `${n} ${w} counter-clockwise (${a.out})`;
}

let suspAi = { feel: "", busy: false, answer: null, error: "", status: null };

// The key row of the Ask AI card: which key the phone uses. The key is set in the app only.
function suspKeyRow(ai) {
  const st = ai.status || {};
  // The phone's own AI needs no key, and answers only while the app is on its screen.
  if (st.engine === "phone") return el("div", { class: "susp-row susp-key" },
    el("span", { class: "note sp", text: st.enabled ? `${st.model} on the phone answers while ZevoSync is open on its screen.` : `${st.model} is not downloaded yet. The download is in the app: Suspension → Ask AI.` }));
  return el("div", { class: "susp-row susp-key" },
    el("span", { class: "note sp", text: st.enabled ? `API key ${st.key_hint} · ${st.used_today} of ${st.daily_limit} today` : "No API key. It is set in the app: Suspension → Ask AI." }));
}

async function suspAskAi() {
  if (!suspAi.feel.trim() || suspAi.busy) return;
  suspAi.busy = true; suspAi.error = ""; suspAi.answer = null; renderSuspensionBody();
  try {
    const res = await fetch("/api/suspension/ask", { method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ feel: suspAi.feel, setup: suspState }) });
    const body = await res.json().catch(() => ({}));
    if (res.ok) suspAi.answer = body; else suspAi.error = (typeof body.detail === "string" && body.detail) || `Error ${res.status}`;
  } catch (e) { suspAi.error = "The phone did not answer."; }
  suspAi.busy = false; renderSuspensionBody();
}

const SUSP_FEELS = ["More support and pop on jumps", "Plusher over roots and chatter", "More rear traction on loose climbs",
  "Less brake dive on steeps", "Calmer at high speed in rough terrain"];

const SUSP_LOCAL = "avinox-suspension-local";
let suspState = null;
let suspSaveTimer = null;
let suspSyncNote = "";

/* A new setup for the kit: the parts' catalog defaults, or the baseline for 180 lb where they give none. */
function suspDefault() {
  const wheel = SUSP_KIT.bike.wheels[0];
  const base = calculateSuspBaseline(180, "balanced", wheel, null);
  for (const side of ["fork", "shock"]) Object.assign(base[side], suspPart(side).default || {});
  return { bike: SUSP_KIT.bike.id, weight_lbs: 180, style: "balanced", wheel, fork: base.fork, shock: base.shock, active_profile: "custom", profiles: [] };
}

/* Fills in what a saved setup (or profile) lacks for the kit, so every dial has a number. */
function suspFill(o, d) {
  for (const side of ["fork", "shock"]) {
    o[side] = o[side] || {};
    if (typeof o[side].psi !== "number") o[side].psi = d[side].psi;
    for (const id of suspIds(side)) { const k = SUSP_ADJ[id].key; if (typeof o[side][k] !== "number") o[side][k] = d[side][k]; }
  }
  for (const side of ["fork", "shock"]) {
    const lever = suspPart(side).lever;
    if (lever && !lever.positions.includes(o[side].lever)) o[side].lever = lever.positions[0];
  }
  if (!SUSP_KIT.bike.wheels.includes(o.wheel)) o.wheel = SUSP_KIT.bike.wheels[0];
  suspWithinLimits(o);
}

async function loadSuspensionData() {
  if (!SUSP_CAT) {
    const r = await fetch("/suspension-catalog.json");
    if (r.status === 401) { location.href = "/login"; return; }
    SUSP_CAT = await r.json();
  }
  let note = "The phone did not answer: changes are kept in this browser only";
  try {
    const res = await fetch("/api/suspension");
    if (res.status === 401) { location.href = "/login"; return; }
    if (res.ok) { suspState = await res.json(); suspSyncNote = ""; }
    else note = `The phone answered HTTP ${res.status}: changes are kept in this browser only`;
  } catch (e) { /* offline: fall back below */ }
  if (!suspState) {
    try { suspState = JSON.parse(localStorage.getItem(SUSP_LOCAL)); } catch (e) { suspState = null; }
    suspSyncNote = note;
  }
  suspUseKit(suspState?.bike, suspState?.fork_part, suspState?.shock_part, suspState?.fork_travel_mm);
  if (!suspState) suspState = suspDefault();
  suspState.bike = SUSP_KIT.bike.id;
  const d = suspDefault();
  suspFill(suspState, d);
  suspState.profiles = suspState.profiles || [];
  suspState.profiles.forEach((p) => suspFill(p, d));
  // Same rule as the phone: no saved choice means the first profile; the old
  // "Working Setup" name means no profile.
  if (!suspState.active_profile) suspState.active_profile = suspState.profiles[0]?.name || "custom";
  else if (suspState.active_profile === "Working Setup") suspState.active_profile = "custom";
}

/* Saves the working setup only; profiles are untouched unless the caller changed them. */
function saveSuspensionData() {
  try { localStorage.setItem(SUSP_LOCAL, JSON.stringify(suspState)); } catch (e) {}
  clearTimeout(suspSaveTimer);
  suspSaveTimer = setTimeout(async () => {
    let note = "The phone did not answer: changes are kept in this browser only";
    try {
      const res = await fetch("/api/suspension", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(suspState) });
      note = res.ok ? "" : `The phone answered HTTP ${res.status}: changes are kept in this browser only`;
    } catch (e) {}
    suspSyncNote = note;
    const n = document.getElementById("susp-sync");
    if (n) { n.textContent = suspSyncNote || "Saved on the phone on each change"; n.classList.toggle("warn", !!suspSyncNote); }
  }, 600);
}

const suspActive = () => suspState.profiles.find((p) => p.name === suspState.active_profile) || null;
const suspGet = (s, id) => s[SUSP_ADJ[id].side][SUSP_ADJ[id].key];

function suspChanges() {
  const p = suspActive();
  if (!p) return [];
  const out = [];
  if (suspState.fork.psi !== p.fork.psi) out.push(["Fork air", p.fork.psi, suspState.fork.psi, " psi"]);
  for (const id of Object.keys(SUSP_ADJ)) {
    const a = SUSP_ADJ[id], now = suspGet(suspState, id), was = suspGet(p, id);
    if (now !== was) out.push([`${a.side === "fork" ? "Fork" : "Shock"} ${a.short}`, was, now, ""]);
  }
  if (suspState.shock.psi !== p.shock.psi) out.push(["Shock air", p.shock.psi, suspState.shock.psi, " psi"]);
  for (const side of ["fork", "shock"]) {
    // A profile saved before the spacers were kept says nothing about them.
    const was = suspSpacers(p, side), now = suspSpacers(suspState, side);
    if (was >= 0 && was !== now) { const sp = suspPart(side).spacers; out.push([`${side === "fork" ? "Fork" : "Shock"} ${suspSpName(sp)}`, suspSpText(sp, was), suspSpText(sp, now), ""]); }
  }
  return out;
}

function suspSnapshot(name) {
  return { name, bike: suspState.bike, weight_lbs: suspState.weight_lbs, style: suspState.style, wheel: suspState.wheel, fork: { ...suspState.fork }, shock: { ...suspState.shock } };
}

function suspModal(build) {
  // Focus moves into the dialog, Tab stays inside it, and closing returns
  // focus to the control that opened it.
  const opener = document.activeElement;
  const focusables = () => [...box.querySelectorAll('button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])')]
    .filter((n) => !n.disabled && n.offsetParent !== null);
  const close = () => {
    overlay.remove(); document.removeEventListener("keydown", keys); renderSuspensionBody();
    const again = opener?.id ? document.getElementById(opener.id) : null;
    (again || (opener?.isConnected ? opener : null))?.focus();
  };
  const keys = (e) => {
    if (e.key === "Escape") { close(); return; }
    if (e.key !== "Tab") return;
    const f = focusables(); if (!f.length) return;
    const first = f[0], last = f[f.length - 1];
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  };
  const box = el("div", { class: "susp-modal card", role: "dialog", "aria-modal": "true" });
  // The editors pass optional parts as null; the DOM would print those as the text "null".
  const fill = box.replaceChildren.bind(box);
  box.replaceChildren = (...kids) => fill(...kids.filter((k) => k != null));
  const overlay = el("div", { class: "susp-overlay", onclick: (e) => { if (e.target === overlay) close(); } }, box);
  document.addEventListener("keydown", keys);
  document.body.append(overlay);
  build(box, close);
  const h = box.querySelector("h2");
  if (h) { h.id ||= "susp-modal-title"; box.setAttribute("aria-labelledby", h.id); }
  (focusables()[0] || box).focus();
  return close;
}

/* Line icons in the nav's style (1.8 stroke, round caps). label = spoken name, or none. */
const ICONS = {
  check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
  turn: '<path d="M20 12a8 8 0 1 1-2.34-5.66"/><path d="M20 4v4.5h-4.5"/>',
  trash: '<path d="M4 7h16M10 11v6M14 11v6M6 7l1 12.5h10L18 7M9 7V4.5h6V7"/>',
  close: '<path d="M6 6l12 12M18 6L6 18"/>',
};
function icon(name, label) {
  const s = el("span", { class: "ico" });
  s.innerHTML = `<svg viewBox="0 0 24 24" ${label ? `role="img" aria-label="${label}"` : 'aria-hidden="true"'}>${ICONS[name]}</svg>`;
  return s;
}

/* Changes several dials at once with a way back: the toast's Undo puts the
   fork and shock settings back as they were and saves that. */
function suspUndoable(what, change) {
  const before = { fork: { ...suspState.fork }, shock: { ...suspState.shock } };
  change();
  saveSuspensionData(); renderSuspensionBody();
  showToast(what, "Undo", () => {
    suspState.fork = before.fork; suspState.shock = before.shock;
    saveSuspensionData(); renderSuspensionBody();
  });
}

function suspHint(text, ok) {
  return el("div", { class: `susp-hint ${ok ? "ok" : ""}` }, el("span", { class: "susp-hint-ico", "aria-hidden": "true" }, icon(ok ? "check" : "turn")), el("span", { text }));
}

function openDialEditor(id) {
  suspModal((box, close) => {
    let cur = id;
    const draw = () => {
      const a = SUSP_ADJ[cur], p = suspActive(), v = suspGet(suspState, cur), pv = p ? suspGet(p, cur) : null;
      const set = (x) => { suspState[a.side][a.key] = suspClamp(cur, x); saveSuspensionData(); draw(); };
      const group = a.out === "faster" ? "rebound" : "compression";
      const title = `${a.side === "fork" ? "Fork" : "Shock"} ${group}${a.partner || a.short.toLowerCase() === group ? "" : ` (${a.short})`}`;
      let dialHtml = "";
      const pair = suspConcentric(cur);
      if (a.max == null || (pair && SUSP_ADJ[a.partner].max == null)) {
        dialHtml = "";
      } else if (pair) {
        const [o, i] = pair;
        const O = SUSP_ADJ[o], I = SUSP_ADJ[i];
        dialHtml = SuspDial.pair({ size: 330, hue: O.hue, innerHue: I.hue, outer: suspGet(suspState, o), outerMax: O.max, outerProfile: p ? suspGet(p, o) : null,
          inner: suspGet(suspState, i), innerMax: I.max, innerProfile: p ? suspGet(p, i) : null, focus: cur === o ? "outer" : "inner", arrows: [a.out, a.in] });
      } else {
        dialHtml = SuspDial.single({ size: 330, max: a.max, value: v, profile: pv, hue: a.hue, every: a.max <= 8 ? 1 : 2, arrows: [a.out, a.in] });
      }
      const dialWrap = el("div", { class: "susp-bigdial" });
      dialWrap.innerHTML = dialHtml;
      const dial = dialWrap.firstElementChild;
      if (dial) {
        const hadFocus = document.activeElement?.id === "susp-dial";
        dial.id = "susp-dial";
        dial.setAttribute("aria-label", `${title}, ${a.part}`);
        SuspDial.turnable(dial, a.max, () => suspGet(suspState, cur), set);
        if (hadFocus) queueMicrotask(() => dial.focus());
      }


      box.replaceChildren(
        el("div", { class: "susp-modal-head" }, el("div", {}, el("h2", { text: title }), el("p", { class: "note", text: a.where })),
          el("button", { type: "button", class: "susp-x", "aria-label": "Close", onclick: close }, icon("close"))),
        a.partner ? (() => {
          const [o, i] = pair || suspIds(a.side).filter((x) => x === cur || x === a.partner);
          return el("div", { class: "susp-seg" },
            el("button", { type: "button", class: cur === o ? "on" : "", text: `${SUSP_ADJ[o].short} · ${SUSP_ADJ[o].part}`, onclick: () => { cur = o; draw(); } }),
            el("button", { type: "button", class: cur === i ? "on" : "", text: `${SUSP_ADJ[i].short} · ${SUSP_ADJ[i].part}`, onclick: () => { cur = i; draw(); } }));
        })() : null,
        dialWrap,
        el("p", { class: "note susp-center", text: a.what }),
        el("div", { class: "susp-steps" },
          el("button", { type: "button", class: "susp-step", onclick: () => set(v < 0 ? 0 : v - 1) }, el("b", { text: "↻ 1 click in" }), el("small", { text: a.in })),
          el("div", { class: "susp-count" }, el("b", { text: suspShow(v) }), el("small", { text: v < 0 ? "not set" : a.max != null ? `of ${a.max} out` : "clicks out" })),
          el("button", { type: "button", class: "susp-step", onclick: () => set(v < 0 ? 0 : v + 1) }, el("b", { text: "1 click out ↺" }), el("small", { text: a.out }))),
        el("div", { class: "susp-actions" },
          el("button", { type: "button", class: "susp-btn ghost", disabled: pv == null || pv < 0 || pv === v,
            text: pv == null || pv < 0 ? "Reset" : `Reset to ${pv}${pv === v || v < 0 ? "" : ` · ${Math.abs(v - pv)} ${pv < v ? "↻" : "↺"}`}`, onclick: () => set(pv) }),
          el("button", { type: "button", class: "susp-btn", text: "Done", onclick: close })),
      );
    };
    draw();
  });
}

function openAirEditor(side) {
  suspModal((box, close) => {
    const fork = side === "fork", g = SUSP_SAG[side], step = g.step, lo = g.lo, hi = suspMaxPsi(side, suspSpacers(suspState, side)), sagMm = g.stroke * g.target / 100;
    const draw = () => {
      const p = suspActive(), v = suspState[side].psi, pv = p ? Math.min(hi, p[side].psi) : null;
      const set = (x) => { suspState[side].psi = Math.max(lo, Math.min(hi, x)); saveSuspensionData(); draw(); };
      box.replaceChildren(
        el("div", { class: "susp-modal-head" }, el("div", {}, el("h2", { text: fork ? "Fork air" : "Shock air" }),
          el("p", { class: "note", text: suspPart(side).air_where || "Air valve" })),
          el("button", { type: "button", class: "susp-x", "aria-label": "Close", onclick: close }, icon("close"))),
        el("div", { class: "susp-steps", style: "margin-top:18px" },
          el("button", { type: "button", class: "susp-step", onclick: () => set(v - step) }, el("b", { text: `− ${step}` }), el("small", { text: "softer" })),
          el("div", { class: "susp-count air" }, el("b", { text: String(v) }), el("small", { text: "psi" })),
          el("button", { type: "button", class: "susp-step", onclick: () => set(v + step) }, el("b", { text: `+ ${step}` }), el("small", { text: "firmer" }))),
        el("p", { text: `Target sag ${g.target}%, about ${(sagMm / 25.4).toFixed(2)}" (${Math.round(sagMm)} mm) of ${g.what}.` }),
        el("p", { class: "note", text: "After adding air, compress it about 25% of travel 10 times to equalize the chambers, then check again." }),
        el("div", { class: "susp-actions" },
          el("button", { type: "button", class: "susp-btn ghost", disabled: pv == null || pv === v,
            text: pv == null ? "Reset" : `Reset to ${pv}${pv === v ? "" : ` · ${pv > v ? "+" : "−"}${Math.abs(pv - v)}`}`, onclick: () => set(pv) }),
          el("button", { type: "button", class: "susp-btn", text: "Done", onclick: close })),
      );
    };
    draw();
  });
}

function openSpacerEditor(side) {
  const sp = suspPart(side).spacers, row = suspSpacerRow(side), name = suspSpName(sp), many = sp.name.endsWith("s"), travel = side === "fork" ? "travel" : "stroke";
  suspModal((box, close) => {
    const draw = () => {
      const v = suspSpacers(suspState, side), first = Math.max(0, row.stock_ebike ?? row.stock ?? 0), stock = row.stock_ebike ?? row.stock ?? null;
      const p = suspActive(), pv = p && suspSpacers(p, side) >= 0 ? Math.min(row.max, suspSpacers(p, side)) : null;
      const set = (x) => { suspSetSpacers(suspState, side, x); saveSuspensionData(); draw(); };
      box.replaceChildren(
        el("div", { class: "susp-modal-head" }, el("div", {}, el("h2", { text: `${side === "fork" ? "Fork" : "Shock"} ${name}` }),
          el("p", { class: "note", text: sp.position ? "A higher position gives more support near the end of the stroke." : `${many ? "They fill part of the air chamber and add" : "It fills part of the air chamber and adds"} support near the end of the ${travel}.` })),
          el("button", { type: "button", class: "susp-x", "aria-label": "Close", onclick: close }, icon("close"))),
        el("div", { class: "susp-steps", style: "margin-top:18px" },
          el("button", { type: "button", class: "susp-step", disabled: v === 0, onclick: () => set(v < 0 ? first : v - 1) }, el("b", { text: `− ${suspSpNum(sp, 1)}` }), el("small", { text: "less support" })),
          el("div", { class: "susp-count" }, el("b", { text: suspSpNum(sp, v) }), el("small", { text: v < 0 ? "not set" : `of ${suspSpText(sp, row.max)}` })),
          el("button", { type: "button", class: "susp-step", disabled: v >= row.max, onclick: () => set(v < 0 ? first : v + 1) }, el("b", { text: `+ ${suspSpNum(sp, 1)}` }), el("small", { text: "more support" }))),
        el("p", { text: `At ${row.mm} mm of ${travel}: ${stock != null ? `${suspSpText(sp, stock)} from the factory, ` : ""}${suspSpText(sp, row.max)} at most.${stock == null ? " The factory setting depends on the bike." : ""}` }),
        sp.psi_hi && sp.psi_hi.from <= row.max ? el("p", { text: `With ${suspSpText(sp, sp.psi_hi.from)} or more, the maximum pressure is ${sp.psi_hi.psi} psi. The app lowers a higher pressure to ${sp.psi_hi.psi} psi.` }) : null,
        sp.note ? el("p", { class: "note", text: sp.note }) : null,
        el("p", { class: "note", text: `Let out all the air before opening the ${side}. A change here also affects sag.` }),
        el("div", { class: "susp-actions" },
          el("button", { type: "button", class: "susp-btn ghost", disabled: pv == null || pv === v, text: pv == null ? "Reset" : `Reset to ${suspSpNum(sp, pv)}`, onclick: () => set(pv) }),
          el("button", { type: "button", class: "susp-btn", text: "Done", onclick: close })),
      );
    };
    draw();
  });
}

function openProfiles() {
  suspModal((box, close) => {
    const draw = () => {
      const changes = suspChanges(), active = suspActive();
      const rowFor = (p) => {
        const on = active && p.name === active.name;
        return el("div", { class: `susp-prof ${on ? "on" : ""}` },
          el("button", { type: "button", class: "susp-prof-main", onclick: () => {
            if (changes.length && !on && !confirm(`${changes.length} unsaved ${changes.length === 1 ? "change" : "changes"} to "${active.name}" will be lost. Load "${p.name}"?`)) return;
            Object.assign(suspState, { weight_lbs: p.weight_lbs, style: p.style, wheel: p.wheel, fork: { ...p.fork, lever: suspState.fork.lever }, shock: { ...p.shock, lever: suspState.shock.lever }, active_profile: p.name });
            saveSuspensionData(); close();
          } },
            el("b", {}, p.name, on ? icon("check", "in use") : null),
            el("span", { class: "mono note", text: `Fork ${p.fork.psi} psi · ${suspDials(p, "fork")}  ·  Shock ${p.shock.psi} psi · ${suspDials(p, "shock")}` })),
          el("button", { type: "button", class: "susp-x", "aria-label": `Delete ${p.name}`, onclick: () => {
            if (!confirm(`Delete "${p.name}"? It is removed for the phone and this page.`)) return;
            suspState.profiles = suspState.profiles.filter((x) => x.name !== p.name);
            if (suspState.active_profile === p.name) suspState.active_profile = "custom";
            saveSuspensionData(); draw();
          } }, icon("trash")));
      };
      box.replaceChildren(
        el("div", { class: "susp-modal-head" }, el("h2", { text: "Profiles" }),
          el("button", { type: "button", class: "susp-x", "aria-label": "Close", onclick: close }, icon("close"))),
        active && changes.length ? el("div", { class: "susp-unsaved" },
          el("b", { text: `${changes.length} unsaved ${changes.length === 1 ? "change" : "changes"} from "${active.name}"` }),
          ...changes.map(([l, a, b, u]) => el("div", { class: "mono", text: `${l}: ${typeof a === "number" ? suspShow(a) : a} → ${typeof b === "number" ? suspShow(b) : b}${u}` })),
          el("button", { type: "button", class: "susp-btn", text: `Save to "${active.name}"`, onclick: () => {
            const i = suspState.profiles.findIndex((x) => x.name === active.name);
            suspState.profiles[i] = suspSnapshot(active.name); saveSuspensionData(); draw();
          } })) : null,
        el("div", { class: "susp-prof-list" }, ...suspState.profiles.map(rowFor)),
        el("div", { class: "susp-actions" },
          el("button", { type: "button", class: "susp-btn ghost", text: "Save as new…", onclick: () => {
            const name = (prompt("Name this profile (e.g. Moab slickrock):") || "").trim();
            if (!name) return;
            const i = suspState.profiles.findIndex((x) => x.name.toLowerCase() === name.toLowerCase());
            if (i >= 0) suspState.profiles[i] = suspSnapshot(suspState.profiles[i].name); else suspState.profiles.push(suspSnapshot(name));
            suspState.active_profile = i >= 0 ? suspState.profiles[i].name : name;
            saveSuspensionData(); draw();
          } }),
          el("button", { type: "button", class: "susp-btn ghost", disabled: !active, text: "No profile", onclick: () => { suspState.active_profile = "custom"; saveSuspensionData(); draw(); } }),
          el("button", { type: "button", class: "susp-btn ghost", disabled: suspState.profiles.length < 1, text: "Compare", onclick: () => compareView() })),
        el("p", { class: "note", text: `Fork values read ${suspIds("fork").map((id) => SUSP_ADJ[id].short).join("/")}, shock ${suspIds("shock").map((id) => SUSP_ADJ[id].short).join("/")}, in clicks out from closed.` }),
      );
    };
    const compareView = () => {
      const opts = [{ ...suspSnapshot("Current dials") }, ...suspState.profiles];
      const selA = el("select", { class: "susp-select" }, ...opts.map((p, i) => el("option", { value: i, text: p.name })));
      const selB = el("select", { class: "susp-select" }, ...opts.map((p, i) => el("option", { value: i, text: p.name })));
      selB.value = opts.length > 1 ? "1" : "0";
      const tbody = el("tbody");
      const upd = () => {
        const A = opts[+selA.value], B = opts[+selB.value];
        const rows = [];
        for (const side of ["fork", "shock"]) {
          const P = side === "fork" ? "Fork" : "Shock";
          rows.push([`${P} air`, A[side].psi, B[side].psi, 1]);
          for (const id of suspIds(side)) rows.push([`${P} ${SUSP_ADJ[id].short}`, A[side][SUSP_ADJ[id].key], B[side][SUSP_ADJ[id].key], 0, id]);
        }
        tbody.replaceChildren(...rows.map(([l, a, b, psi, id]) => {
          const d = b - a;
          const w = d === 0 ? "same" : a < 0 || b < 0 ? "—" : psi ? `${d > 0 ? "+" : ""}${d} psi` : d > 0 ? `${d} ${SUSP_ADJ[id].out}` : `${-d} ${SUSP_ADJ[id].in}`;
          return el("tr", {}, el("td", { text: l }), el("td", { class: "mono", text: suspShow(a) }), el("td", { class: "mono", text: suspShow(b) }),
            el("td", { class: d ? "susp-amber" : "note", text: w }));
        }));
      };
      selA.onchange = upd; selB.onchange = upd; upd();
      box.replaceChildren(
        el("div", { class: "susp-modal-head" }, el("h2", { text: "Compare setups" }),
          el("button", { type: "button", class: "susp-x", "aria-label": "Back", onclick: draw }, icon("close"))),
        el("div", { class: "susp-two" }, el("label", {}, el("span", { class: "note", text: "A" }), selA), el("label", {}, el("span", { class: "note", text: "B" }), selB)),
        el("table", { class: "susp-table" }, el("thead", {}, el("tr", {}, el("th", { text: "Setting" }), el("th", { text: "A" }), el("th", { text: "B" }), el("th", { text: "B vs A" }))), tbody),
        el("p", { class: "note", text: "Clicks are counted out from closed: more clicks is softer for compression and faster for rebound." }),
        el("button", { type: "button", class: "susp-btn", text: "Back to profiles", onclick: draw }),
      );
    };
    draw();
  });
}

let suspRoot = null;

function renderSuspensionBody() {
  if (!suspRoot) return;
  const s = suspState, p = suspActive(), changes = suspChanges();
  const changedAdj = (...ids) => ids.filter((id) => p && suspGet(s, id) !== suspGet(p, id));
  const badgeFor = (...ids) => {
    const c = changedAdj(...ids);
    if (!c.length) return null;
    if (c.length > 1) return `${c.length} changed`;
    const d = suspGet(s, c[0]) - suspGet(p, c[0]);
    return `${SUSP_ADJ[c[0]].short} ${d > 0 ? "+" : ""}${d}`;
  };
  const vals = (items) => el("div", { class: "susp-vals" }, ...items.map(([n, v, u, ch]) =>
    el("span", {}, el("span", { class: "note", text: n + " " }), el("b", { class: ch ? "susp-amber" : "", text: typeof v === "number" ? suspShow(v) : String(v) }), el("span", { class: "note", text: u }))));
  const tile = (label, badge, onclick, ...kids) => el(onclick ? "button" : "div", { type: onclick ? "button" : null, class: "susp-tile", onclick },
    el("span", { class: "susp-tile-label", text: label }), badge ? el("span", { class: "susp-badge", text: badge }) : null, ...kids);
  const svgNode = (html) => { const d = el("div", { class: "susp-dialwrap" }); d.innerHTML = html; return d; };
  const view = (t) => el("div", { class: "susp-view", text: t });

  // Header: profile pill
  const pill = el("button", { type: "button", class: `susp-pill ${!p ? "none" : changes.length ? "mod" : "ok"}`, onclick: openProfiles,
    text: `${p ? p.name : "No profile"}${changes.length ? ` • ${changes.length} unsaved` : " ▾"}` });

  // Rider (inline on the web: there is room)
  const base = calculateSuspBaseline(s.weight_lbs, s.style, s.wheel, s);
  const wv = el("b", { class: "mono", text: `${s.weight_lbs} lb` });
  const rider = el("section", { class: "card susp-rider" },
    el("div", { class: "susp-row" }, el("h2", { text: "Rider and bike" }), el("span", { class: "sp" }), wv),
    el("input", { type: "range", min: "120", max: "260", step: "1", value: String(s.weight_lbs), "aria-label": "Weight with gear",
      oninput: (e) => { s.weight_lbs = +e.target.value; wv.textContent = `${s.weight_lbs} lb`; saveSuspensionData(); },
      onchange: () => renderSuspensionBody() }),
    el("div", { class: "susp-two" },
      el("label", {}, el("span", { class: "note", text: "Riding style" }),
        el("select", { class: "susp-select", onchange: (e) => { s.style = e.target.value; saveSuspensionData(); renderSuspensionBody(); } },
          ...[["balanced", "Balanced"], ["plush", "Plush"], ["enduro", "Enduro"], ["park", "Bike park"]].map(([k, t]) => el("option", { value: k, text: t, selected: s.style === k })))),
      el("label", {}, el("span", { class: "note", text: "Rear wheel" }),
        el("select", { class: "susp-select", onchange: (e) => { s.wheel = e.target.value; saveSuspensionData(); renderSuspensionBody(); } },
          ...SUSP_KIT.bike.wheels.map((w, i) => el("option", { value: w, text: (w === "mullet" ? "27.5\" mullet" : `${w}"`) + (i === 0 ? " (stock)" : ""), selected: s.wheel === w }))))),
    el("div", { class: "susp-row" },
      el("span", { class: "note sp", text: `Suggested start: fork ${base.fork.psi} psi, ${suspDials(base, "fork")} · shock ${base.shock.psi} psi, ${suspDials(base, "shock")}.` }),
      el("button", { type: "button", class: "susp-btn ghost", text: "Set dials to suggested start", onclick: () => suspUndoable("Dials set to the suggested start", () => {
        s.fork = { ...base.fork, lever: s.fork.lever }; s.shock = { ...base.shock, lever: s.shock.lever };
      }) })),
    s.wheel !== SUSP_KIT.bike.wheels[0] ? el("p", { class: "susp-amber", text: "Also set the wheel size in Avinox Ride." }) : null,
  );

  const isCh = (id) => changedAdj(id).length > 0;
  const lever = (side) => {
    const l = suspPart(side).lever;
    if (!l) return null;
    return [el("span", { class: "note", text: l.label }), el("div", { class: "susp-lever" }, ...l.positions.map((v, i) =>
      el("button", { type: "button", class: s[side].lever === v ? `on ${i === 0 ? "open" : "firm"}` : "", text: v,
        onclick: (e) => { e.stopPropagation(); s[side].lever = v; saveSuspensionData(); renderSuspensionBody(); } })))];
  };
  const miniDial = (id) => {
    const a = SUSP_ADJ[id];
    return el("button", { type: "button", class: "susp-mini", onclick: () => openDialEditor(id) },
      a.max != null ? svgNode(SuspDial.single({ size: 92, max: a.max, value: suspGet(s, id), profile: p ? suspGet(p, id) : null, hue: a.hue, nums: false })) : null,
      vals([[a.short, suspGet(s, id), suspOf(id), isCh(id)]]));
  };
  const airBadge = (side) => p && s[side].psi !== p[side].psi ? `${s[side].psi - p[side].psi > 0 ? "+" : ""}${s[side].psi - p[side].psi} psi` : null;
  const spacerBtn = (side) => {
    const sp = suspPart(side).spacers, row = suspSpacerRow(side);
    if (!row) return null;
    const v = suspSpacers(s, side), was = p ? suspSpacers(p, side) : -1;
    return el("button", { type: "button", class: "susp-btn ghost", id: `susp-spacers-${side}`, onclick: () => openSpacerEditor(side) },
      `${suspSpBrief(sp)} `, el("b", { class: was >= 0 && was !== v ? "susp-amber" : "", text: suspSpNum(sp, v) }), v < 0 ? "" : `/${suspSpNum(sp, row.max)}`);
  };
  const partCard = (side) => {
    const part = suspPart(side), g = SUSP_SAG[side], sagMm = g.stroke * g.target / 100;
    const spec = [part.name, side === "fork" ? (part.travel_mm ? `${part.travel_mm} mm` : null) : SUSP_KIT.bike.shock_size, `sag ${g.target}% (${(sagMm / 25.4).toFixed(2)}")`].filter(Boolean).join(", ");
    const kids = [el("div", { class: "susp-row" }, el("h2", { text: side === "fork" ? "Fork" : "Shock" }), el("span", { class: "note", text: spec }))];
    const layout = suspLayout(side), hasLeverTile = layout.some((r) => r.tiles.some((t) => t.type === "lever"));
    for (const row of layout) {
      if (row.note) kids.push(view(row.note));
      kids.push(el("div", { class: "susp-tiles" }, ...row.tiles.map((t) => {
        if (t.type === "air") {
          const lv = hasLeverTile ? [] : (lever(side) || []);
          if (side === "fork") return el("div", { class: "susp-tile" },
            el("span", { class: "susp-tile-label", text: t.label || "Air" }),
            airBadge(side) ? el("span", { class: "susp-badge", text: airBadge(side) }) : null,
            el("button", { type: "button", class: "susp-mini", "aria-label": `Fork air, ${s.fork.psi} psi`, onclick: () => openAirEditor(side) },
              svgNode(SuspDial.airCap(130, part.air_hue || "black")), vals([["Air", s[side].psi, " psi", !!airBadge(side)]])), spacerBtn(side), ...lv);
          return el("div", { class: "susp-tile" },
            el("span", { class: "susp-tile-label", text: t.label || "Air" }),
            airBadge(side) ? el("span", { class: "susp-badge", text: airBadge(side) }) : null,
            el("button", { type: "button", class: "susp-airbig", onclick: () => openAirEditor(side) },
              el("b", { class: airBadge(side) ? "susp-amber" : "", text: String(s[side].psi) }), el("span", { class: "note", text: " psi" })),
            spacerBtn(side), ...lv);
        }
        if (t.type === "lever") return el("div", { class: "susp-tile" }, el("span", { class: "susp-tile-label", text: t.label || "Lever" }), ...(lever(side) || []));
        if (t.type === "pair") {
          const [o, i] = suspConcentric(`${side}_${t.of[0]}`), O = SUSP_ADJ[o], I = SUSP_ADJ[i];
          return tile(t.label, badgeFor(o, i), () => openDialEditor(i),
            O.max != null && I.max != null ? svgNode(SuspDial.pair({ size: 130, hue: O.hue, innerHue: I.hue, outer: suspGet(s, o), outerMax: O.max, inner: suspGet(s, i), innerMax: I.max,
              outerProfile: p ? suspGet(p, o) : null, innerProfile: p ? suspGet(p, i) : null, nums: false })) : null,
            vals([[O.short, suspGet(s, o), suspOf(o), isCh(o)], [I.short, suspGet(s, i), suspOf(i), isCh(i)]]));
        }
        if (t.type === "dials") {
          const ids = t.of.map((k) => `${side}_${k}`);
          const b = badgeFor(...ids);
          return el("div", { class: "susp-tile" }, el("span", { class: "susp-tile-label", text: t.label || "Dials" }),
            b ? el("span", { class: "susp-badge", text: b }) : null,
            el("div", { class: "susp-minis" }, ...ids.map(miniDial)));
        }
        return el("div", { class: "susp-tile susp-legend" }, ...["Outer ring = high speed", "Inner knob = low speed", "0 = turned fully clockwise", "Count clicks out ↺"].map((x) => el("span", { class: "note", text: x })));
      })));
    }
    return el("section", { class: "card" }, ...kids);
  };
  const fork = partCard("fork"), shock = partCard("shock");

  // Diagnose
  const symptoms = suspSymptoms(s);
  const remedy = el("div", { class: "susp-remedy", hidden: true });
  const diag = el("section", { class: "card" },
    el("div", { class: "susp-row" }, el("h2", { text: "Symptoms" }), el("span", { class: "note", text: "Pick a symptom to apply a change to the dials." })),
    el("select", { class: "susp-select", onchange: (e) => {
      const sym = symptoms[+e.target.value];
      if (!sym) { remedy.hidden = true; return; }
      remedy.hidden = false;
      remedy.replaceChildren(el("b", { text: sym.summary }), el("p", { text: sym.remedy }),
        ...sym.fixes.map((x) => el("button", { type: "button", class: "susp-btn", text: `Apply: ${x.action}`, onclick: () => suspUndoable(`Applied: ${x.action}`, () => x.apply(s)) })));
    } }, el("option", { value: "", text: "What does it feel like?" }), ...symptoms.map((x, i) => el("option", { value: i, text: x.name }))),
    remedy,
  );


  // Sag: enter the measured sag, see it against the target and the air to fix it.
  const sagRow = (side) => {
    const c = SUSP_SAG[side], r = suspSagRead(s, side);
    const input = el("input", { type: "number", class: "susp-select susp-sag-in", min: "0", max: String(c.stroke), step: String(c.mmStep),
      value: r ? String(r.mm) : "", placeholder: "mm", "aria-label": `${c.label} sag in mm`,
      onchange: (e) => {
        const mm = parseFloat(e.target.value);
        s.sag = s.sag || {};
        if (mm > 0) s.sag[side] = { mm, psi: s[side].psi, at: new Date().toISOString().slice(0, 10) };
        else delete s.sag[side];
        saveSuspensionData(); renderSuspensionBody();
      } });
    const targetMm = c.stroke * c.target / 100;
    let hint = null;
    if (r && r.stale) hint = suspHint(`Measured at ${r.measuredPsi} psi; the air is now ${s[side].psi} psi.`, false);
    else if (r && r.ok) hint = suspHint(`${r.pct.toFixed(1)}% is on target.`, true);
    else if (r) {
      const d = r.suggest - s[side].psi;
      hint = el("div", { class: "susp-hint" }, el("span", { class: "susp-hint-ico", "aria-hidden": "true" }, icon("turn")),
        el("span", { class: "sp", text: `${r.pct > c.target ? "Sag above target" : "Sag below target"}. About ${r.suggest} psi (${d > 0 ? "+" : ""}${d}).` }),
        d ? el("button", { type: "button", class: "susp-btn", text: `Set ${r.suggest} psi`, onclick: () => { s[side].psi = r.suggest; saveSuspensionData(); renderSuspensionBody(); } }) : null);
    }
    return el("div", { class: "susp-sag" },
      el("div", { class: "susp-row" },
        el("b", { text: c.label }), el("span", { class: "note sp", text: `target ${c.target}% = ${targetMm.toFixed(1)} mm (${(targetMm / 25.4).toFixed(2)}") of ${c.what}` })),
      el("div", { class: "susp-row" }, input, el("span", { class: "note", text: "mm" }),
        r ? el("b", { class: `mono ${r.ok ? "" : "susp-amber"}`, text: `${r.pct.toFixed(1)}%` }) : el("span", { class: "note", text: "not measured" }),
        r ? el("span", { class: "note", text: `${(r.mm / 25.4).toFixed(2)}" · at ${r.measuredPsi} psi${r.at ? ` · ${r.at}` : ""}` }) : null),
      hint,
      el("details", { class: "note" }, el("summary", { text: "How to measure" }), el("p", { text: c.how })));
  };
  const sag = el("section", { class: "card" },
    el("div", { class: "susp-row" }, el("h2", { text: "Sag" }), el("span", { class: "note", text: "Set air first, then damping." })),
    sagRow("fork"), sagRow("shock"));

  // Ask AI: describe a feel, get small changes to apply.
  const ai = suspAi, ans = ai.answer;
  const ta = el("textarea", { class: "susp-select susp-ai-in", rows: "3", placeholder: "e.g. The rear feels dead on jumps and I want more pop, but keep it grippy on roots.",
    oninput: (e) => { ai.feel = e.target.value; askBtn.disabled = aiOff || ai.busy || !ai.feel.trim(); } });
  ta.value = ai.feel;
  const aiOff = ai.status && !ai.status.enabled;
  const askBtn = el("button", { type: "button", class: "susp-btn", disabled: aiOff || ai.busy || !ai.feel.trim(), text: ai.busy ? "Thinking…" : "Ask AI", onclick: suspAskAi });
  let result = null;
  if (ai.error) result = el("p", { class: "susp-amber", text: ai.error });
  else if (ans) {
    const live = ans.changes.filter((c) => s[c.side][c.key] !== c.to);
    result = el("div", { class: "susp-remedy" },
      el("p", { text: ans.summary }),
      ans.changes.length ? el("div", { class: "susp-ai-list" }, ...ans.changes.map((c) => {
        const done = s[c.side][c.key] === c.to;
        return el("div", { class: `susp-ai-row ${done ? "done" : ""}` },
          el("div", { class: "susp-row" }, el("b", { text: c.label }),
            el("span", { class: "mono", text: `${c.from} → ${c.to}${c.unit === "psi" ? " psi" : ""}` }),
            el("span", { class: "note sp", text: done ? "applied" : suspTurnWords(c.setting, c.from, c.to) })),
          el("span", { class: "note", text: c.why }));
      })) : el("p", { class: "note", text: "No dial changes suggested." }),
      ans.notes && ans.notes.length ? el("ul", { class: "note susp-ai-notes" }, ...ans.notes.map((n) => el("li", { text: n }))) : null,
      el("div", { class: "susp-actions" },
        el("button", { type: "button", class: "susp-btn", disabled: !live.length, text: live.length ? `Apply ${live.length} ${live.length === 1 ? "change" : "changes"}` : "Applied",
          onclick: () => suspUndoable(`Applied ${live.length} ${live.length === 1 ? "change" : "changes"}`, () => { live.forEach((c) => { s[c.side][c.key] = c.to; }); }) }),
        el("button", { type: "button", class: "susp-btn ghost", text: "Clear", onclick: () => { ai.answer = null; renderSuspensionBody(); } })),
      el("p", { class: "note", text: "Applies to the dials here." }));
  }
  const aiCard = el("section", { class: "card" },
    el("div", { class: "susp-row" }, el("h2", { text: "Ask AI" }), el("span", { class: "note", text: "Describe how the bike should feel; get suggested dial changes." })),
    el("div", { class: "susp-chips" }, ...SUSP_FEELS.map((f) => el("button", { type: "button", class: "susp-chip", text: f,
      onclick: () => { ai.feel = f; renderSuspensionBody(); } }))),
    ta,
    el("div", { class: "susp-row" }, el("span", { class: "note sp", text: aiOff ? (ai.status.engine === "phone" ? "Off until the model is downloaded in the app." : "Off until a key is added in the app.") : ai.status && ai.status.engine === "phone" ? "Uses the current dials." : "Uses the sag readings and current dials." }), askBtn),
    result,
    suspKeyRow(ai));

  // Bike: the build, and a fork or shock fitted instead of the stock one.
  const partSelect = (side) => {
    const stock = SUSP_KIT.bike[side], list = suspPartsFor(SUSP_KIT.bike, side), makers = new Map();
    const option = (x, text) => el("option", { value: x.id, text, selected: SUSP_KIT[side].id === x.id });
    // The maker is the first word of every name in the catalog.
    for (const x of list.slice(1)) { const m = x.name.split(" ")[0]; if (!makers.has(m)) makers.set(m, []); makers.get(m).push(option(x, x.name)); }
    return el("label", {}, el("span", { class: "note", text: side === "fork" ? "Fork fitted" : `Shock fitted (this bike takes ${SUSP_KIT.bike.shock_size})` }),
      el("select", { class: "susp-select", onchange: (e) => suspPickKit(SUSP_KIT.bike.id, side === "fork" ? e.target.value : SUSP_KIT.fork.id, side === "shock" ? e.target.value : SUSP_KIT.shock.id, side === "shock" ? SUSP_SAG.fork.stroke : undefined) },
        option(list[0], `${list[0].name} (stock)`), ...[...makers].map(([m, opts]) => el("optgroup", { label: m }, ...opts))));
  };
  const fitted = (side) => SUSP_KIT[side].id !== SUSP_KIT.bike[side];
  const travels = fitted("fork") ? suspTravels(SUSP_KIT.fork).sort((a, b) => a - b) : [];
  const travelSelect = travels.length > 1 ? el("label", {}, el("span", { class: "note", text: "Fork travel" }),
    el("select", { class: "susp-select", onchange: (e) => suspResize(+e.target.value) }, ...travels.map((mm) => el("option", { value: mm, text: `${mm} mm`, selected: SUSP_SAG.fork.stroke === mm })))) : null;
  const fitNotes = [fitted("fork") && SUSP_SAG.fork.stroke > 160 ? SUSP_KIT.bike.fork_note : null, fitted("shock") ? (SUSP_KIT.bike.fit_notes || {})[SUSP_KIT.shock.id] : null,
    fitted("fork") ? SUSP_KIT.fork.note : null, fitted("shock") ? SUSP_KIT.shock.note : null].filter(Boolean);
  const bikeCard = el("section", { class: "card" },
    el("div", { class: "susp-row" }, el("h2", { text: "Bike" }), el("span", { class: "note", text: "Each bike and each fitted part keeps its own dials and profiles." })),
    el("div", { class: "susp-two" },
      el("label", {}, el("span", { class: "note", text: "Build" }),
        el("select", { class: "susp-select", onchange: (e) => suspPickKit(e.target.value) },
          ...SUSP_CAT.bikes.map((b) => el("option", { value: b.id, text: b.status === "full" ? b.name : `${b.name} (some settings not published)`, selected: SUSP_KIT.bike.id === b.id })))),
      travelSelect || el("span", {})),
    el("div", { class: "susp-two" }, partSelect("fork"), partSelect("shock")),
    SUSP_KIT.bike.missing ? el("p", { class: "note", text: SUSP_KIT.bike.missing }) : null,
    ...fitNotes.map((t) => el("p", { class: "note", text: t })));

  suspRoot.replaceChildren(
    el("div", { class: "susp-head" }, el("div", {}, el("p", { class: "note", style: "margin:0", text: `${SUSP_KIT.bike.name}: ${SUSP_KIT.fork.short} fork, ${SUSP_KIT.shock.short} shock. Clicks are counted out from fully closed.` })), pill),
    bikeCard,
    el("div", { class: "susp-grid" }, el("div", { class: "susp-col" }, fork, sag), el("div", { class: "susp-col" }, shock, rider, diag, aiCard)),
    el("p", { id: "susp-sync", class: `note susp-center ${suspSyncNote ? "warn" : ""}`, text: suspSyncNote || "Saved on the phone on each change" }),
  );
}

async function renderSuspension() {
  await loadSuspensionData();
  try { const r = await fetch("/api/suspension/ask"); if (r.ok) suspAi.status = await r.json(); } catch (e) {}
  suspRoot = el("div", { class: "susp" });
  view.replaceChildren(suspRoot);
  renderSuspensionBody();
}
