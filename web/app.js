/* ZevoSync dashboard. Plain JS, no build step.
   Overview (#/), one ride (#/ride/<id>), what's collected (#/data). */
"use strict";

const view = document.getElementById("view");
const tip = document.getElementById("tip");
const css = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();

// ---------- preferences (per-viewer conveniences only) ----------
const store = {
  get(k, d) { try { return localStorage.getItem(k) ?? d; } catch { return d; } },
  set(k, v) { try { localStorage.setItem(k, v); } catch { /* private mode */ } },
};
let units = store.get("avinox-units", "mi");      // "mi" (default) | "km"
let theme = store.get("avinox-theme", "dark");    // "dark" (default) | "light"
let rideSort = store.get("avinox-sort", "date");  // ride-table sort key
let rideDir = store.get("avinox-dir", "-1") === "1" ? 1 : -1; // -1 high→low, 1 low→high
let rideGroup = store.get("avinox-group", "0") === "1"; // month subtotals on/off
let rideView = store.get("avinox-rview", "table");  // "table" | "calendar"
let range = store.get("avinox-range", "all");     // all | year | 90 | 30
// Rides shorter than this (a bike switched on in the garage, a test) are left out of the
// lists and totals unless the rider shows them on the Rides page.
const SHORT_KM = 0.8; // half a mile
let showShort = store.get("avinox-short", "0") === "1";
const isShort = (r) => (r.distance_km ?? 0) < SHORT_KM;

// ---------- formatting ----------
const KM_PER_MI = 1.609344;
const M_PER_FT = 0.3048;
const dist = (km, d = 1) => (km == null ? "—" : (units === "mi" ? km / KM_PER_MI : km).toFixed(d));
const distUnit = () => (units === "mi" ? "mi" : "km");
const speed = (kmh, d = 1) => (kmh == null ? "—" : (units === "mi" ? kmh / KM_PER_MI : kmh).toFixed(d));
const speedUnit = () => (units === "mi" ? "mph" : "km/h");
const elev = (m) => (m == null ? "—" : Math.round(units === "mi" ? m / M_PER_FT : m).toLocaleString());
const elevUnit = () => (units === "mi" ? "ft" : "m");
const temp = (c, d = 0) => (c == null ? "—" : (units === "mi" ? c * 9 / 5 + 32 : c).toFixed(d));
const tempUnit = () => (units === "mi" ? "°F" : "°C");
// Unit labels coming from the API are metric; show them in the chosen system.
const unitLabel = (u) => (units !== "mi" ? u : ({ km: "mi", "km/h": "mph", m: "ft", "°C": "°F" }[u] || u));
const num = (v, d = 0) => (v == null ? "—" : Number(v).toLocaleString(undefined, { maximumFractionDigits: d, minimumFractionDigits: d }));
const pct = (v) => (v == null ? "—" : `${Math.round(v)}%`);

function dur(s) {
  if (s == null) return "—";
  if (s < 60) return `${Math.round(s)} s`;
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60); // whole minutes, as in the phone app
  return h ? `${h} h ${m} min` : `${m} min`;
}
function hours(s) { return s == null ? "—" : (s / 3600).toFixed(1); }
const dateFmt = new Intl.DateTimeFormat(undefined, { weekday: "short", month: "short", day: "numeric", year: "numeric" });
const timeFmt = new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit" });
const shortDate = new Intl.DateTimeFormat(undefined, { month: "short", day: "numeric" });
function when(iso) { const d = new Date(iso); return `${dateFmt.format(d)}, ${timeFmt.format(d)}`; }
const shortWhen = (iso) => { const d = new Date(iso); return `${shortDate.format(d)}, ${d.getFullYear()}`; };
const monthFmt = new Intl.DateTimeFormat(undefined, { month: "long", year: "numeric" });
function groupByMonth(list) {
  const out = []; let key = null;
  for (const r of list) {
    const k = monthFmt.format(new Date(r.start));
    if (k !== key) { key = k; out.push({ month: k, rides: [] }); }
    out.at(-1).rides.push(r);
  }
  return out;
}
function ago(iso) {
  const s = (Date.now() - new Date(iso).getTime()) / 1000;
  if (s < 90) return "just now";
  if (s < 5400) return `${Math.round(s / 60)} min ago`;
  if (s < 129600) return `${Math.round(s / 3600)} h ago`;
  return `${Math.round(s / 86400)} days ago`;
}

// ---------- color: interpolate a ramp in OKLab (even perceived steps) ----------
function hexToLab(hex) {
  const n = parseInt(hex.slice(1), 16);
  const lin = (c) => { c /= 255; return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; };
  const r = lin(n >> 16), g = lin((n >> 8) & 255), b = lin(n & 255);
  const l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
  const m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
  const s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
  return [0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s,
    1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s,
    0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s];
}
function labToHex([L, A, B]) {
  const l = (L + 0.3963377774 * A + 0.2158037573 * B) ** 3;
  const m = (L - 0.1055613458 * A - 0.0638541728 * B) ** 3;
  const s = (L - 0.0894841775 * A - 1.291485548 * B) ** 3;
  const gam = (c) => { c = Math.max(0, Math.min(1, c)); return c <= 0.0031308 ? 12.92 * c : 1.055 * c ** (1 / 2.4) - 0.055; };
  const rgb = [4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
    -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
    -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s];
  return "#" + rgb.map((c) => Math.round(gam(c) * 255).toString(16).padStart(2, "0")).join("");
}
function mixOklab(stops, t) {
  const seg = Math.min(Math.floor(t * (stops.length - 1)), stops.length - 2);
  const u = t * (stops.length - 1) - seg;
  const a = hexToLab(stops[seg]), b = hexToLab(stops[seg + 1]);
  return labToHex(a.map((v, i) => v + (b[i] - v) * u));
}

// ---------- DOM helpers (text always via textContent) ----------
// A short message at the bottom with one action (Undo). Replaces any earlier one.
function showToast(text, actionLabel, action, ms = 8000) {
  document.querySelector(".toast")?.remove();
  const t = el("div", { class: "labtoast toast", role: "status" }, el("span", { text }),
    actionLabel ? el("button", { type: "button", text: actionLabel, onclick: () => { t.remove(); action(); } }) : null);
  document.body.append(t);
  setTimeout(() => t.remove(), ms);
}

function el(tag, attrs = {}, ...kids) {
  const n = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v == null || v === false) continue;
    if (k === "class") n.className = v;
    else if (k === "text") n.textContent = v;
    else if (k.startsWith("on")) n.addEventListener(k.slice(2), v);
    else n.setAttribute(k, v === true ? "" : v);
  }
  for (const kid of kids.flat()) if (kid != null) n.append(kid.nodeType ? kid : document.createTextNode(String(kid)));
  return n;
}
const SVG = "http://www.w3.org/2000/svg";
function svg(tag, attrs = {}) {
  const n = document.createElementNS(SVG, tag);
  for (const [k, v] of Object.entries(attrs)) n.setAttribute(k, v);
  return n;
}

function tile(label, value, unit, foot, cls = "") {
  return el("div", { class: `card tile ${cls}` },
    el("div", { class: "label", text: label }),
    el("div", { class: "value" }, value, unit ? el("small", { text: unit }) : null),
    foot ? el("div", { class: "foot", text: foot }) : null);
}

// ---------- tooltip ----------
function showTip(evOrRect, rows) {
  tip.replaceChildren(...rows.map(([v, k, color]) =>
    el("div", {}, color ? el("span", { class: "key line", style: `background:${color};margin-right:6px;vertical-align:middle` }) : null,
      el("span", { class: "v", text: v }), " ", el("span", { class: "k", text: k }))));
  tip.hidden = false;
  const r = evOrRect.getBoundingClientRect ? evOrRect.getBoundingClientRect() : null;
  const x = r ? r.left + r.width / 2 : evOrRect.clientX;
  const y = r ? r.top : evOrRect.clientY;
  const w = tip.offsetWidth, h = tip.offsetHeight;
  tip.style.left = `${Math.min(Math.max(8, x - w / 2), innerWidth - w - 8)}px`;
  tip.style.top = `${Math.max(8, y - h - 10)}px`;
}
function hideTip() { tip.hidden = true; }

// ---------- data ----------
async function api(path, background = false) {
  // "X-Background": the 5-minute refresh, which does not keep the phone's server awake.
  const r = await fetch(path, { headers: background ? { Accept: "application/json", "X-Background": "1" } : { Accept: "application/json" } });
  // Served from the phone: the session ended (server restart, new passcode).
  if (r.status === 401) { location.href = "/login"; throw new Error("Sign in"); }
  if (!r.ok) throw new Error(`${path}: HTTP ${r.status}`);
  return r.json();
}
let cache = null;
async function loadAll(force = false, background = false) {
  if (cache && !force) return cache;
  const [rides, latest, zones] = await Promise.all([
    api("/api/rides?limit=5000", background),
    api("/api/latest", background).catch(() => null),
    api("/api/hr-zones", background).catch(() => null),
  ]);
  setCustomModes(rides.assist_modes);
  cache = { rides: rides.rides, latest, zones };
  return cache;
}

function inRange(ride) {
  if (!showShort && isShort(ride)) return false;
  if (range === "all") return true;
  const t = new Date(ride.start);
  const now = new Date();
  if (range === "year") return t.getFullYear() === now.getFullYear();
  return now - t <= Number(range) * 86400e3;
}

// ---------- charts: columns (SVG) ----------
// Clean axis: a step of 1, 2, 2.5 or 5 x 10^k, at most 4 intervals.
function niceScale(v) {
  if (!(v > 0)) return { max: 1, step: 0.25, n: 4 };
  const raw = v / 4, p = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * p).find((x) => x >= raw);
  const n = Math.ceil(v / step - 1e-9);
  return { max: n * step, step, n };
}
function columnChart(items, { yLabel, fmt, color = "var(--accent)", height = 190 }) {
  const box = el("div", { class: "chart" });
  if (!items.length) { box.append(el("div", { class: "empty", text: "No rides in this range." })); return box; }
  const draw = () => {
    const W = Math.max(280, box.clientWidth || 600), H = height;
    const m = { l: 40, r: 6, t: 8, b: 24 };
    const iw = W - m.l - m.r, ih = H - m.t - m.b;
    const { max, step, n } = niceScale(Math.max(...items.map((d) => d.value)));
    const s = svg("svg", { viewBox: `0 0 ${W} ${H}`, height: H, role: "img", "aria-label": yLabel });
    for (let i = 0; i <= n; i++) {
      const v = step * i, y = m.t + ih - (v / max) * ih;
      s.append(svg("line", { class: i ? "gridline" : "baseline", x1: m.l, x2: W - m.r, y1: y, y2: y }));
      const t = svg("text", { class: "tick", x: m.l - 6, y: y + 4, "text-anchor": "end" });
      t.textContent = fmt(v, true);
      s.append(t);
    }
    const band = iw / items.length;
    const bw = Math.min(24, Math.max(2, band * 0.62));
    const every = Math.ceil(items.length / Math.max(1, Math.floor(iw / 56)));
    items.forEach((d, i) => {
      const cx = m.l + band * i + band / 2;
      const h = Math.max(d.value > 0 ? 1 : 0, (d.value / max) * ih);
      const x = cx - bw / 2, y = m.t + ih - h, r = Math.min(4, bw / 2, h);
      const hit = svg("rect", { class: "hit", x: m.l + band * i, y: m.t, width: band, height: ih, tabindex: 0 });
      hit.setAttribute("aria-label", `${d.label}: ${fmt(d.value)}`);
      const show = () => showTip(hit, [[fmt(d.value), d.label], ...(d.extra || [])]);
      hit.addEventListener("pointerenter", show);
      hit.addEventListener("focus", show);
      hit.addEventListener("pointerleave", hideTip);
      hit.addEventListener("blur", hideTip);
      if (d.onClick) { hit.style.cursor = "pointer"; hit.addEventListener("click", d.onClick); }
      s.append(hit);
      // Rounded data-end, square at the baseline.
      const bar = svg("path", {
        class: "bar",
        d: `M${x},${y + h} V${y + r} Q${x},${y} ${x + r},${y} H${x + bw - r} Q${x + bw},${y} ${x + bw},${y + r} V${y + h} Z`,
      });
      bar.style.fill = color;
      bar.style.pointerEvents = "none";
      s.append(bar);
      if (i % every === 0) {
        const t = svg("text", { class: "tick", x: cx, y: H - 6, "text-anchor": "middle" });
        t.textContent = d.tick;
        s.append(t);
      }
    });
    box.replaceChildren(s);
  };
  requestAnimationFrame(draw);
  new ResizeObserver(() => draw()).observe(box);
  return box;
}

// Two series on one shared axis (same unit), as lines with end-dots.
function lineChart(points, series, { fmt, height = 190, floor = 0 }) {
  const box = el("div", { class: "chart" });
  if (!points.length) { box.append(el("div", { class: "empty", text: "No rides in this range." })); return box; }
  const draw = () => {
    const W = Math.max(280, box.clientWidth || 600), H = height;
    const m = { l: 40, r: 10, t: 10, b: 24 };
    const iw = W - m.l - m.r, ih = H - m.t - m.b;
    const top = Math.max(...points.flatMap((p) => series.map((s) => p[s.key] ?? floor)));
    const { max: span, step, n } = niceScale(top - floor);
    const x = (i) => m.l + (points.length === 1 ? iw / 2 : (iw * i) / (points.length - 1));
    const y = (v) => m.t + ih - ((v - floor) / span) * ih;
    const s = svg("svg", { viewBox: `0 0 ${W} ${H}`, height: H, role: "img" });
    for (let i = 0; i <= n; i++) {
      const v = floor + step * i;
      s.append(svg("line", { class: i ? "gridline" : "baseline", x1: m.l, x2: W - m.r, y1: y(v), y2: y(v) }));
      const t = svg("text", { class: "tick", x: m.l - 6, y: y(v) + 4, "text-anchor": "end" });
      t.textContent = fmt(v, true);
      s.append(t);
    }
    const every = Math.ceil(points.length / Math.max(1, Math.floor(iw / 56)));
    points.forEach((p, i) => {
      if (i % every) return;
      const t = svg("text", { class: "tick", x: x(i), y: H - 6, "text-anchor": "middle" });
      t.textContent = p.tick;
      s.append(t);
    });
    for (const se of series) {
      const d = points.map((p, i) => (p[se.key] == null ? null : `${x(i)},${y(p[se.key])}`)).filter(Boolean);
      const path = svg("polyline", { class: "line", points: d.join(" ") });
      path.style.stroke = se.color;
      s.append(path);
      const last = [...points.keys()].reverse().find((i) => points[i][se.key] != null);
      if (last != null) {
        const dot = svg("circle", { class: "dot", cx: x(last), cy: y(points[last][se.key]), r: 4 });
        dot.style.fill = se.color;
        s.append(dot);
      }
    }
    // Crosshair: snaps to the nearest ride; one readout for both series.
    const cross = svg("line", { class: "baseline", y1: m.t, y2: m.t + ih, visibility: "hidden" });
    s.append(cross);
    const hit = svg("rect", { class: "hit", x: m.l, y: m.t, width: iw, height: ih, tabindex: 0 });
    let idx = points.length - 1;
    const show = (i) => {
      idx = i;
      cross.setAttribute("x1", x(i)); cross.setAttribute("x2", x(i)); cross.setAttribute("visibility", "visible");
      const p = points[i];
      const r = s.getBoundingClientRect(), sx = r.width / W;
      showTip({ clientX: r.left + x(i) * sx, clientY: r.top + m.t * sx }, [
        ...series.map((se) => [p[se.key] == null ? "—" : fmt(p[se.key]), se.label, se.color]),
        ["", p.label],
      ]);
    };
    hit.addEventListener("pointermove", (e) => {
      const r = s.getBoundingClientRect();
      const px = ((e.clientX - r.left) / r.width) * W;
      show(Math.max(0, Math.min(points.length - 1, Math.round(((px - m.l) / iw) * (points.length - 1)))));
    });
    hit.addEventListener("focus", () => show(idx));
    hit.addEventListener("keydown", (e) => {
      if (e.key === "ArrowLeft") show(Math.max(0, idx - 1));
      if (e.key === "ArrowRight") show(Math.min(points.length - 1, idx + 1));
    });
    const hide = () => { cross.setAttribute("visibility", "hidden"); hideTip(); };
    hit.addEventListener("pointerleave", hide);
    hit.addEventListener("blur", hide);
    s.append(hit);
    box.replaceChildren(s);
  };
  requestAnimationFrame(draw);
  new ResizeObserver(() => draw()).observe(box);
  const legend = el("ul", { class: "legend" }, series.map((se) =>
    el("li", {}, el("span", { class: "key line", style: `background:${se.color}` }), se.label)));
  return el("div", {}, box, legend);
}
// One share ribbon + a key grid that repeats every value (so nothing is
// hover-only and low-contrast colours always carry a label).
function shareBlock(rows, { aria, emptyText, timeWord = "time" }) {
  const total = rows.reduce((a, r) => a + r.seconds, 0);
  if (!total) return el("div", { class: "empty", text: emptyText });
  const share = (r) => `${(100 * r.seconds / total).toFixed(1)}%`;
  const ribbon = el("div", { class: "ribbon", role: "img", "aria-label": aria },
    rows.filter((r) => r.seconds > 0).map((r) => {
      const seg = el("div", { style: `flex:${r.seconds};background:${r.color}`, tabindex: 0 });
      const show = () => showTip(seg, [[share(r), r.label], [dur(r.seconds), timeWord]]);
      seg.addEventListener("pointerenter", show); seg.addEventListener("focus", show);
      seg.addEventListener("pointerleave", hideTip); seg.addEventListener("blur", hideTip);
      return seg;
    }));
  const grid = el("div", { class: "sharegrid" }, rows.flatMap((r) => [
    el("span", { class: "lab" }, el("span", { class: "key", style: `background:${r.color}` }), r.label,
      r.sub ? el("small", { text: r.sub }) : null),
    el("b", { class: r.seconds ? "" : "dim", text: share(r) }),
    el("span", { class: "t", text: dur(r.seconds) }),
  ]));
  return el("div", {}, ribbon, grid);
}

// A card with a title row: title on the left, a short aside on the right.
function panel(title, aside, ...kids) {
  return el("div", { class: "card" },
    el("header", {}, el("h2", { text: title }), aside == null ? null : aside.nodeType ? aside : el("span", { text: aside })),
    ...kids);
}

// Heart-rate zones: five steps of one red (--z1..--z5), like the HR route.
const ZONE_NAMES = ["Z1 Recovery", "Z2 Endurance", "Z3 Tempo", "Z4 Threshold", "Z5 Max"];
function zoneRows(secs, bounds) {
  return ZONE_NAMES.map((name, i) => ({
    label: name,
    sub: i === 0 ? `under ${bounds[0]} bpm` : i === 4 ? `${bounds[3]}+ bpm` : `${bounds[i - 1]}–${bounds[i] - 1} bpm`,
    color: `var(--z${i + 1})`,
    seconds: secs[i] || 0,
  }));
}
// Gear shades, low → high, for the route, the chart and the time in gear.
const GEAR_RAMP = { light: ["#b5e3ea", "#0b7f92", "#043a44"], dark: ["#17606b", "#35c3d6", "#d0f6fb"] };
const gearShade = (g, lo, hi) => mixOklab(GEAR_RAMP[theme === "dark" ? "dark" : "light"], hi > lo ? (g - lo) / (hi - lo) : 0);
// Lowest and highest known value. A loop, because spreading a very long ride into Math.min overflows the stack.
function extent(vals) {
  let lo = Infinity, hi = -Infinity;
  for (const v of vals) if (v != null) { if (v < lo) lo = v; if (v > hi) hi = v; }
  return [lo, hi];
}
// Moving time per rear gear, easiest first. 0 = the bike did not know the gear yet.
function gearRows(gears, speeds) {
  const secs = {};
  gears.forEach((g, i) => { if (g > 0 && speeds[i] > 0) secs[g] = (secs[g] || 0) + 1; });
  const used = Object.keys(secs).map(Number).sort((a, b) => a - b);
  const [lo, hi] = extent(gears);
  return used.map((g) => ({
    label: `Gear ${g}`, seconds: secs[g],
    color: gearShade(g, lo, hi),
  }));
}
function zonesOf(hr, bounds) {
  const out = [0, 0, 0, 0, 0];
  for (const h of hr) {
    if (h == null) continue;
    let z = 0;
    while (z < 4 && h >= bounds[z]) z++;
    out[z]++;
  }
  return out;
}

// Assist levels: one fixed colour per level (--a0..--a5, never by rank), the
// same on the map, the ride ribbon, the share bars and the phone app.
const ASSIST_COLOR = { 0: "var(--a0)", 1: "var(--a1)", 2: "var(--a2)", 3: "var(--a3)", 4: "var(--a4)", 5: "var(--a5)" };
// Mode numbers as the bike reports them over Bluetooth (captures 2-3,
// docs/FINDINGS.md §2) and in ride files.
const ASSIST_NAMES = { 0: "Off", 1: "Eco", 2: "Trail", 3: "Turbo", 4: "Auto", 5: "Boost" };
// Modes made in the Avinox app, by number: {name, dark, light}. They come with the ride list.
let customModes = {};
function setCustomModes(modes) {
  customModes = modes || {};
  let sheet = document.getElementById("custom-modes");
  if (!sheet) document.head.append(sheet = el("style", { id: "custom-modes" }));
  const vars = (theme) => Object.entries(customModes).map(([n, m]) => `--a${Number(n)}: ${m[theme]};`).join(" ");
  sheet.textContent = `:root { ${vars("dark")} } :root[data-theme="light"] { ${vars("light")} }`;
}
const assistName = (lvl) => ASSIST_NAMES[lvl] || customModes[lvl]?.name || `Level ${lvl}`;
const assistColor = (lvl) => ASSIST_COLOR[lvl] || (customModes[lvl] ? `var(--a${Number(lvl)})` : "var(--a0)");
function assistBlock(seconds, emptyText = "No moving time in this range.") {
  const rows = Object.keys(seconds || {}).filter((l) => seconds[l] > 0)
    .sort((a, b) => seconds[b] - seconds[a])
    .map((l) => ({ label: assistName(l), color: assistColor(l), seconds: seconds[l], sub: `level ${l}` }));
  return shareBlock(rows, { aria: "Moving time by assist level", emptyText, timeWord: "moving" });
}

// ---------- overview ----------
function weekStart(d) {
  const x = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  x.setDate(x.getDate() - ((x.getDay() + 6) % 7)); // Monday
  return x;
}
function weeklyDistance(rides) {
  if (!rides.length) return [];
  const byWeek = new Map();
  for (const r of rides) {
    const k = weekStart(new Date(r.start)).getTime();
    const w = byWeek.get(k) || { km: 0, n: 0 };
    w.km += r.distance_km; w.n += 1;
    byWeek.set(k, w);
  }
  // Every week from the first to the last, so gaps show as empty weeks.
  const keys = [...byWeek.keys()].sort((a, b) => a - b);
  const out = [];
  for (let t = new Date(keys[0]); t.getTime() <= keys.at(-1); t.setDate(t.getDate() + 7)) {
    const w = byWeek.get(t.getTime()) || { km: 0, n: 0 };
    const label = `Week of ${shortDate.format(t)}`;
    out.push({
      value: units === "mi" ? w.km / KM_PER_MI : w.km,
      label, tick: shortDate.format(t),
      extra: [[String(w.n), w.n === 1 ? "ride" : "rides"]],
    });
  }
  return out;
}

const toUnitDist = (km) => (units === "mi" ? km / KM_PER_MI : km);
const RANGE_PRESETS = [["all", "All time"], ["year", "This year"], ["90", "90 days"], ["30", "30 days"]];
const rangeWord = () => ({ all: "all time", year: "this year", 90: "last 90 days", 30: "last 30 days" }[range] || "");
function periodPills() {
  return el("div", { class: "pills", role: "group", "aria-label": "Date range" },
    RANGE_PRESETS.map(([k, label]) => el("button", {
      type: "button", "aria-pressed": String(range === k), text: label,
      onclick: () => { range = k; store.set("avinox-range", k); render(); },
    })));
}
function setTools(...nodes) { document.getElementById("tools").replaceChildren(...nodes.filter(Boolean)); }

// Battery used in %; a merged ride says it itself, as it may have been charged in between.
function battUse(r) {
  if (r.battery_used_pct != null) return r.battery_used_pct;
  return r.battery_start == null || r.battery_end == null ? null : r.battery_start - r.battery_end;
}

// Range estimate: today's battery divided by your average battery use per
// distance (sum of battery drop / sum of distance over every ride that has
// both). Only an estimate: terrain, assist level and cold change it a lot.
function batteryPerDist(all) {
  const rs = all.filter((r) => r.battery_start != null && r.battery_end != null && r.distance_km > 0);
  const drop = rs.reduce((a, r) => a + Math.max(0, battUse(r)), 0);
  const d = rs.reduce((a, r) => a + toUnitDist(r.distance_km), 0);
  return rs.length && drop > 0 && d > 0 ? { per: drop / d, n: rs.length } : null;
}

// Phone check-in: the value, a foot line and whether it is stale.
function syncInfo(latest) {
  const s = latest.last_sync, full = latest.last_full_sync;
  if (!s) return { value: "—", foot: "Not synced yet", stale: false };
  const stale = Date.now() - new Date(s.at).getTime() > 2 * 86400e3;
  // Since app 0.4.0 most check-ins only look for Avinox Ride activity; a full
  // sync (rides copied over adb) runs after it, or every 6 hours. App 0.5.0+
  // syncs directly from the bike over Bluetooth.
  let foot;
  if (s.failed) foot = `${s.failed} failed: ${s.message}`;
  else if (s.mode === "check") foot = `No Avinox Ride activity. Full sync ${full ? ago(full.at) : "—"}`;
  else if (s.mode === "bike") foot = s.message ? s.message : "Bike sync";
  else foot = `Full sync: ${s.rides_on_phone} ${s.rides_on_phone === 1 ? "ride" : "rides"} on phone, ${s.sent} new`;
  if (stale) foot = `No check-in for over 2 days. ${foot}`;
  return { value: ago(s.at), foot, stale };
}

function batteryCard(latest, all) {
  const b = latest.battery_pct;
  const level = b == null ? "" : b <= 20 ? "low" : b <= 35 ? "warn" : "";
  const color = level === "low" ? "var(--crit)" : level === "warn" ? "var(--warn)" : "var(--accent)";
  const live = latest.battery_source === "live";
  const at = live && latest.battery_at ? latest.battery_at : latest.as_of;
  const cells = el("div", {
    class: "cells", role: "meter", "aria-label": "Battery", "aria-valuemin": 0, "aria-valuemax": 100, "aria-valuenow": b,
  }, Array.from({ length: 10 }, (_, i) => {
    const f = b == null ? 0 : Math.max(0, Math.min(1, (b - i * 10) / 10));
    const style = f >= 1 ? `background:${color};border-color:transparent`
      : f > 0 ? `background:linear-gradient(90deg, ${color} ${Math.round(f * 100)}%, transparent ${Math.round(f * 100)}%)` : "";
    return el("i", { style });
  }));
  const est = b == null ? null : batteryPerDist(all.filter((r) => !isShort(r)));
  const rangeBox = est ? el("div", { class: "range" },
    el("div", { class: "num" }, `≈${num(b / est.per, 1)}`, el("span", { class: "unit", text: distUnit() })),
    el("small", { text: `Estimate: ${num(est.per, 1)}% per ${distUnit()}, average of ${est.n} ${est.n === 1 ? "ride" : "rides"}` })) : null;
  const sy = syncInfo(latest);
  return el("div", { class: "card batt-card" },
    el("div", { class: "batt-head" },
      el("span", { class: "lbl", text: live ? "Battery now" : "Battery at the end of the last ride" }),
      el("span", { class: "note", text: when(at) })),
    el("div", { class: "batt-top" },
      el("div", { class: "batt" }, b == null ? "—" : String(b), el("small", { text: "%" })),
      rangeBox),
    level ? el("div", { class: `batt-warn ${level}`, text: level === "low" ? "▲ Very low" : "▲ Low" }) : null,
    cells,
    el("div", { class: "batt-meta" },
      el("div", {}, el("span", { class: "lbl", text: "Odometer" }),
        el("b", {}, dist(latest.odometer_km, 0), el("span", { class: "unit", text: distUnit() })), el("small", { text: "lifetime, drive unit" })),
      el("div", {}, el("span", { class: "lbl", text: "Phone" }),
        el("b", { text: sy.value }), el("small", { class: sy.stale ? "stale" : "", text: sy.foot })),
      el("div", {}, el("span", { class: "lbl", text: "Rides stored" }),
        el("b", { text: String(all.length) }), el("small", { text: "all time" }))));
}

async function renderOverview() {
  const { rides: all, latest, zones } = await loadAll();
  const rides = all.filter(inRange);
  const asc = [...rides].sort((a, b) => new Date(a.start) - new Date(b.start));
  const sum = (k) => rides.reduce((a, r) => a + (r[k] || 0), 0);
  const battUsed = rides.reduce((a, r) => a + (battUse(r) ?? 0), 0);
  setTools(periodPills());

  // Lead with what the rider asks before and after a ride: charge and range, how the
  // last ride went, and whether drain per mile is getting worse. Totals come after.
  const newest = [...all].filter((r) => !isShort(r)).sort(RIDE_SORTS.date)[0];
  const row1 = el("div", { class: "row1" },
    latest ? batteryCard(latest, all) : el("div", { class: "card empty", text: "No rides yet." }),
    newest ? lastRideCard(newest) : null);

  const fmtDist = (v, axis) => (axis ? num(v, v % 1 ? 1 : 0) : `${v.toFixed(1)} ${distUnit()}`);
  const efficiency = asc.filter((r) => r.distance_km >= 1 && r.battery_start != null && r.battery_end != null).map((r) => ({
    t: new Date(r.start).getTime(),
    value: Math.max(0, battUse(r) / toUnitDist(r.distance_km)),
    label: when(r.start),
    extra: [[`${r.battery_start}% → ${r.battery_end}%`, "battery"], [`${dist(r.distance_km)} ${distUnit()}`, "distance"]],
    onClick: () => { location.hash = `#/ride/${r.id}`; },
  }));
  const totals = el("div", { class: "card totals" },
    el("header", {}, el("h2", { text: "Totals" }), el("span", { text: rangeWord() })),
    el("dl", {},
      total("Distance", dist(sum("distance_km"), 0), distUnit(), `${rides.length} ${rides.length === 1 ? "ride" : "rides"}`),
      total("Moving time", hours(sum("moving_time_s")), "h", null),
      total("Climbing", elev(sum("ascent_m")), elevUnit(), null),
      total("Average speed", speed(sum("moving_time_s") ? sum("distance_km") / (sum("moving_time_s") / 3600) : null), speedUnit(), "while moving")));
  const row2 = el("section", { class: "row2" },
    panel(`Battery per ${distUnit()}`, "% of pack, lower is better",
      scatterChart(efficiency, { fmt: (v, axis) => (axis ? num(v, v % 1 ? 1 : 0) : `${v.toFixed(2)}% per ${distUnit()}`), height: 220 }),
      el("p", { class: "note", style: "margin:6px 0 0", text: "Each dot is a ride; the dashed line is the trend." })),
    totals);

  const recent = [...rides].sort(RIDE_SORTS.date);
  const tableCard = el("section", {}, el("div", { class: "card", style: "padding:6px 6px 4px" },
    el("header", { style: "padding:8px 10px 0" }, el("h2", { text: "Recent rides" }),
      el("div", { class: "rtools" }, powerKey(),
        el("a", { class: "cardlink", href: "#/rides", text: `All ${rides.length} ${rides.length === 1 ? "ride" : "rides"}` }))),
    recent.length ? ridesTable(recent, zones, { limit: 5, sortable: false }) : el("div", { class: "empty", text: "No rides in this range." })));

  const weekly = weeklyDistance(asc);
  const weekSpan = weekly.length ? `${weekly[0].tick} – ${weekly.at(-1).tick}` : "";
  const assist = {};
  for (const r of rides) for (const [k, v] of Object.entries(r.assist_seconds || {})) assist[k] = (assist[k] || 0) + v;
  const perRide = asc.map((r) => ({
    label: when(r.start), tick: shortDate.format(new Date(r.start)),
    rider: r.avg_rider_power_w, motor: r.avg_motor_power_w,
  }));
  const row3 = el("section", { class: "row3" },
    panel(`${units === "mi" ? "Miles" : "Kilometers"} per week`, weekSpan,
      columnChart(weekly, { yLabel: "Distance per week", fmt: fmtDist, color: "var(--accent)", height: 180 })),
    panel("Assist level", "share of moving time", assistBlock(assist)),
    panel("Average power per ride", "W, while moving",
      lineChart(perRide, [
        { key: "rider", label: "Rider", color: css("--you") },
        { key: "motor", label: "Motor", color: css("--motor") },
      ], { fmt: (v, axis) => (axis ? num(v) : `${Math.round(v)} W`) })),
    hrTrendCard(asc, rides, zones),
    zonesCard(rides, zones));
  view.replaceChildren(row1, row2, tableCard, row3);
}

function total(label, value, unit, foot) {
  return el("div", {}, el("dt", { class: "lbl", text: label }),
    el("dd", {}, el("span", { class: "num" }, value, unit ? el("span", { class: "unit", text: unit }) : null),
      foot ? el("small", { text: foot }) : null));
}

// The newest ride: what it was and the battery it took.
function lastRideCard(r) {
  const d = toUnitDist(r.distance_km);
  const drop = r.battery_start != null && r.battery_end != null ? Math.max(0, battUse(r)) : null;
  const per = drop != null && d >= 0.5 ? drop / d : null;
  const fresh = Date.now() - new Date(r.start).getTime() < 36 * 3600e3;
  const open = () => { location.hash = `#/ride/${r.id}`; };
  return el("a", { class: "card lastride", href: `#/ride/${r.id}`, "aria-label": `Open the last ride, ${when(r.start)}` },
    el("header", {}, el("span", { class: "lbl", text: fresh ? "Latest ride, new" : "Latest ride" }), el("span", { class: "note", text: when(r.start) })),
    el("div", { class: "lr-main" },
      el("span", { class: "num big" }, dist(r.distance_km), el("span", { class: "unit", text: distUnit() })),
      el("span", { class: "lr-side" },
        el("span", {}, el("b", { class: "num" }, elev(r.ascent_m)), ` ${elevUnit()} climbed`),
        el("span", {}, el("b", { class: "num" }, dur(r.moving_time_s || r.duration_s)), " moving"))),
    drop == null ? null : el("div", { class: "lr-batt" },
      el("span", {}, "Battery ", el("b", { class: "num" }, `${r.battery_start}% → ${r.battery_end}%`)),
      per == null ? null : el("span", {}, el("b", { class: "num" }, `${num(per, 1)}%`), ` per ${distUnit()}`)),
    el("span", { class: "cardlink" }, "Open the ride"));
}

const powerKey = () => el("ul", { class: "legend", style: "margin:0" },
  el("li", {}, el("span", { class: "key", style: "background:var(--you)" }), "Rider"),
  el("li", {}, el("span", { class: "key", style: "background:var(--motor)" }), "Motor"));

// Battery used per distance, one dot per ride on a time axis, with a
// least-squares trend line. Hover/focus reads a ride out; click opens it.
function scatterChart(points, { fmt, height = 190 }) {
  const box = el("div", { class: "chart" });
  if (!points.length) { box.append(el("div", { class: "empty", text: "No rides in this range." })); return box; }
  const draw = () => {
    const W = Math.max(240, box.clientWidth || 400), H = height;
    const m = { l: 34, r: 8, t: 10, b: 24 };
    const iw = W - m.l - m.r, ih = H - m.t - m.b;
    const { max, step, n } = niceScale(Math.max(...points.map((p) => p.value)));
    const t0 = points[0].t, t1 = points.at(-1).t, span = Math.max(1, t1 - t0);
    const x = (t) => m.l + 6 + (points.length === 1 ? (iw - 12) / 2 : ((t - t0) / span) * (iw - 12));
    const y = (v) => m.t + ih - (v / max) * ih;
    const s = svg("svg", { viewBox: `0 0 ${W} ${H}`, height: H, role: "img", "aria-label": "Battery per distance by ride" });
    for (let i = 0; i <= n; i++) {
      const v = step * i;
      s.append(svg("line", { class: i ? "gridline" : "baseline", x1: m.l, x2: W - m.r, y1: y(v), y2: y(v) }));
      const tx = svg("text", { class: "tick", x: m.l - 6, y: y(v) + 4, "text-anchor": "end" });
      tx.textContent = fmt(v, true);
      s.append(tx);
    }
    const ticks = Math.max(2, Math.min(5, Math.floor(iw / 70)));
    for (let i = 0; i < ticks; i++) {
      const t = t0 + (span * i) / (ticks - 1);
      const tx = svg("text", { class: "tick", x: x(t), y: H - 6, "text-anchor": i === 0 ? "start" : i === ticks - 1 ? "end" : "middle" });
      tx.textContent = shortDate.format(new Date(t));
      s.append(tx);
    }
    if (points.length >= 3) {
      let sx = 0, sy = 0, sxy = 0, sxx = 0;
      for (const p of points) { sx += p.t; sy += p.value; sxy += p.t * p.value; sxx += p.t * p.t; }
      const k = points.length, den = k * sxx - sx * sx;
      if (den) {
        const a = (k * sxy - sx * sy) / den, b0 = (sy - a * sx) / k;
        const clampV = (v) => Math.max(0, Math.min(max, v));
        s.append(svg("line", { class: "trend", x1: x(t0), x2: x(t1), y1: y(clampV(a * t0 + b0)), y2: y(clampV(a * t1 + b0)) }));
      }
    }
    const dots = points.map((p) => {
      const c = svg("circle", { class: "pt", cx: x(p.t), cy: y(p.value), r: 3.6 });
      c.style.fill = "var(--accent)";
      s.append(c);
      return c;
    });
    const ring = svg("circle", { r: 6, fill: "none", stroke: "var(--ink)", "stroke-width": 1.5, visibility: "hidden" });
    s.append(ring);
    const hit = svg("rect", { class: "hit", x: m.l, y: m.t, width: iw, height: ih, tabindex: 0 });
    let idx = points.length - 1;
    const show = (i) => {
      idx = i;
      ring.setAttribute("cx", dots[i].getAttribute("cx")); ring.setAttribute("cy", dots[i].getAttribute("cy"));
      ring.setAttribute("visibility", "visible");
      const p = points[i], r = s.getBoundingClientRect(), sc = r.width / W;
      showTip({ clientX: r.left + x(p.t) * sc, clientY: r.top + (y(p.value) - 6) * sc }, [[fmt(p.value), p.label], ...(p.extra || [])]);
    };
    const nearest = (e) => {
      const r = s.getBoundingClientRect(), px = ((e.clientX - r.left) / r.width) * W;
      let best = 0, bd = Infinity;
      points.forEach((p, i) => { const d = Math.abs(x(p.t) - px); if (d < bd) { bd = d; best = i; } });
      return best;
    };
    hit.addEventListener("pointermove", (e) => show(nearest(e)));
    hit.addEventListener("click", (e) => { const p = points[nearest(e)]; if (p.onClick) p.onClick(); });
    hit.addEventListener("focus", () => show(idx));
    hit.addEventListener("keydown", (e) => {
      if (e.key === "ArrowLeft") show(Math.max(0, idx - 1));
      if (e.key === "ArrowRight") show(Math.min(points.length - 1, idx + 1));
      if (e.key === "Enter" && points[idx].onClick) points[idx].onClick();
    });
    const hide = () => { ring.setAttribute("visibility", "hidden"); hideTip(); };
    hit.addEventListener("pointerleave", hide);
    hit.addEventListener("blur", hide);
    hit.style.cursor = "pointer";
    s.append(hit);
    box.replaceChildren(s);
  };
  requestAnimationFrame(draw);
  new ResizeObserver(() => draw()).observe(box);
  return box;
}

// Avg heart rate per ride, oldest → newest, with a 5-ride rolling mean so the
// trend shows through ride-to-ride noise. Rides without HR are left out. The
// header carries the range's average, max and dominant zone.
function hrTrendCard(asc, rides, zones) {
  const hr = asc.filter((r) => r.avg_heart_rate != null);
  const pts = hr.map((r, i) => {
    const win = hr.slice(Math.max(0, i - 4), i + 1);
    return {
      label: when(r.start), tick: shortDate.format(new Date(r.start)),
      hr: r.avg_heart_rate,
      roll: win.length < 3 ? null : win.reduce((a, w) => a + w.avg_heart_rate, 0) / win.length,
    };
  });
  const lo = hr.length ? Math.min(...hr.map((r) => r.avg_heart_rate)) : 0;
  const avgHR = hr.length ? Math.round(hr.reduce((a, r) => a + r.avg_heart_rate, 0) / hr.length) : null;
  const maxHR = Math.max(0, ...rides.map((r) => r.max_heart_rate || 0));
  const ids = rides.map((r) => r.id);
  const aside = avgHR == null ? "no heart-rate data" : el("span", { class: "hrz" },
    `avg ${avgHR}, max ${maxHR || "—"} bpm`, zones ? miniZoneBar(zoneSecs(ids, zones)) : null,
    zones ? zoneName(dominantZone(ids, zones)) : null);
  return panel("Average heart rate per ride", aside,
    lineChart(pts, [
      { key: "hr", label: "Ride avg", color: css("--hr") },
      { key: "roll", label: "5-ride average", color: css("--ink2") },
    ], { fmt: (v, axis) => (axis ? num(v) : `${Math.round(v)} bpm`), floor: Math.max(0, Math.floor((lo - 10) / 10) * 10) }),
    el("p", { class: "note", style: "margin:6px 0 0", text: "The grey line is the 5-ride average; rides without heart-rate data are skipped." }));
}

// Odometer at the end of each ride (the drive unit's lifetime count, so it
// also includes riding that was never synced to the phone).
// Zone of one average-HR value, and the dominant zone / per-zone seconds for
// a set of rides. Used by the dense overview stat bar and ride table.
function hrZone(bpm, bounds) {
  if (bpm == null || !bounds || !bounds.length) return null;
  let z = 0;
  while (z < 4 && bpm >= bounds[z]) z++;
  return z;
}
const zoneVar = (z) => (z == null ? "var(--mute)" : `var(--z${z + 1})`);
const zoneName = (z) => (z == null ? "—" : ["Z1", "Z2", "Z3", "Z4", "Z5"][z]);
function zoneSecs(rideIds, zones) {
  const t = [0, 0, 0, 0, 0];
  if (zones) for (const id of rideIds) (zones.rides[id] || []).forEach((s, i) => { t[i] += s; });
  return t;
}
function dominantZone(rideIds, zones) {
  const t = zoneSecs(rideIds, zones);
  const m = Math.max(...t);
  return m > 0 ? t.indexOf(m) : null;
}
function miniZoneBar(secs) {
  const tot = secs.reduce((a, b) => a + b, 0) || 1;
  return el("span", { class: "zbar mini" }, secs.map((sv, i) =>
    el("span", { style: `flex:${sv / tot || 0.0001};background:var(--z${i + 1})` })));
}

function zonesCard(rides, zones) {
  if (!zones || !zones.hr_max) return panel("Time in heart-rate zones", null, el("div", { class: "empty", text: "No heart-rate data yet." }));
  const secs = [0, 0, 0, 0, 0];
  for (const r of rides) (zones.rides[r.id] || []).forEach((n, i) => { secs[i] += n; });
  const card = panel("Time in heart-rate zones", `max ${zones.hr_max} bpm`,
    shareBlock(zoneRows(secs, zones.bounds), { aria: "Time in heart-rate zones", emptyText: "No heart-rate data in this range." }));
  const input = el("input", { type: "number", min: 100, max: 230, step: 1, value: zones.hr_max, "aria-label": "Max heart rate", id: "hrmax-in" });
  const save = async (value) => {
    const r = await fetch("/api/settings/hr-max", {
      method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ hr_max: value }),
    });
    if (!r.ok) {
      let msg = `Error ${r.status}`;
      if (r.status === 422) msg = "Enter 100–230";
      else {
        try { const d = (await r.json()).detail; if (typeof d === "string" && d) msg = d; } catch (e) { /* no JSON body */ }
      }
      input.setCustomValidity(msg); input.reportValidity(); return;
    }
    await loadAll(true);
    render();
  };
  card.append(el("div", { class: "hrmax" },
    el("label", { text: "Max HR", for: "hrmax-in" }), input, el("span", { text: "bpm" }),
    el("button", { type: "button", text: "Save", onclick: () => save(Number(input.value)) }),
    zones.source === "set"
      ? el("button", { type: "button", class: "link", text: `Use highest recorded (${zones.observed_max})`, onclick: () => save(null) })
      : el("span", { class: "note", text: "Highest recorded" })));
  card.append(el("p", { class: "note", style: "margin:8px 0 0", text: "Zones are % of max HR: Z1 under 60, Z2 60–70, Z3 70–80, Z4 80–90, Z5 90+." }));
  return card;
}

function setSort(k) {
  // A new column starts high→low (date: newest first); clicking the same
  // column again reverses it. Persisted per viewer.
  if (k === rideSort) rideDir = -rideDir;
  else { rideSort = k; rideDir = -1; }
  store.set("avinox-sort", k);
  store.set("avinox-dir", String(rideDir));
  render();
}
function toggleGroup() {
  rideGroup = !rideGroup;
  store.set("avinox-group", rideGroup ? "1" : "0");
  render();
}

// Sort value per column key; null = no data, which always sorts last.
const RIDE_KEYS = {
  date: (r) => new Date(r.start).getTime(),
  dist: (r) => r.distance_km,
  time: (r) => r.moving_time_s,
  climb: (r) => r.ascent_m,
  speed: (r) => r.avg_speed_kmh,
  hr: (r) => r.avg_heart_rate,
  maxhr: (r) => r.max_heart_rate,
  rider: (r) => r.avg_rider_power_w,
  motor: (r) => r.avg_motor_power_w,
  batt: battUse,
  drain: (r) => r.battery_pct_per_km,
};
// dir -1 = high→low (newest first for date), 1 = low→high.
function rideCmp(key, dir) {
  const f = RIDE_KEYS[key] || RIDE_KEYS.date;
  return (a, b) => {
    const va = f(a), vb = f(b);
    if (va == null || vb == null) return (va == null) - (vb == null);
    return dir * (va - vb) || RIDE_KEYS.date(b) - RIDE_KEYS.date(a);
  };
}
const RIDE_SORTS = { date: rideCmp("date", -1) };

const dayFmt = new Intl.DateTimeFormat(undefined, { weekday: "short", month: "short", day: "numeric" });

// Ride rows: battery start→end drawn as a track (the used part of the pack),
// and the you/motor power split as one bar, rider blue and motor orange.
function ridesTable(rides, zones, { limit = 0, sortable = true } = {}) {
  const cmp = sortable ? rideCmp(rideSort, rideDir) : RIDE_SORTS.date;
  const sorted = [...rides].sort(cmp);
  const battCell = (r) => {
    const td = el("td", { class: "right" });
    if (r.battery_start == null || r.battery_end == null) { td.textContent = "—"; return td; }
    const low = r.battery_end <= 20;
    const lo = Math.max(0, Math.min(r.battery_start, r.battery_end)), w = Math.abs(r.battery_start - r.battery_end);
    td.append(`${r.battery_start}% → `, el("b", { class: low ? "lowtag" : "", text: `${r.battery_end}%` }),
      el("span", { class: "trk", role: "img", "aria-label": `Battery ${r.battery_start}% to ${r.battery_end}%` },
        el("i", { style: `left:${lo}%;width:${Math.max(w, 1)}%;background:${low ? "var(--crit)" : "var(--accent)"}` })));
    return td;
  };
  const powerCell = (r) => {
    const td = el("td", { class: "right" });
    const y = r.avg_rider_power_w, m = r.avg_motor_power_w;
    if (y == null && m == null) { td.textContent = "—"; return td; }
    const tot = (y || 0) + (m || 0);
    td.append(el("span", { style: "color:var(--you)", text: num(y) }), " / ",
      el("span", { style: "color:var(--motor)", text: num(m) }), " W",
      el("span", { class: "split", role: "img", "aria-label": `Rider ${num(y)} W, motor ${num(m)} W` },
        el("i", { style: `width:${tot ? (100 * (y || 0)) / tot : 0}%;background:var(--you)` }),
        el("i", { style: "flex:1;background:var(--motor)" })));
    return td;
  };
  const hrCell = (r) => {
    const z = zones ? hrZone(r.avg_heart_rate, zones.bounds) : null;
    const td = el("td", { class: "right" });
    if (r.avg_heart_rate == null) { td.textContent = "—"; return td; }
    td.append(el("span", { class: "hrz" }, String(r.avg_heart_rate),
      el("span", { class: "zdot", style: `background:${zoneVar(z)}`, title: zoneName(z) })));
    return td;
  };
  // [sortKey(s), header, cell(r) -> <td>, shown on a phone]. On a narrow screen only
  // the ride, distance, battery and drain columns stay; the rest are on the ride page.
  const td = (text, right = true) => el("td", { class: right ? "right" : "", text });
  const cols = [
    ["date", "Ride", (r) => {
      const d = new Date(r.start);
      return el("td", {}, el("div", { class: "dcell" }, el("b", { text: dayFmt.format(d) }),
        el("small", { text: d.getFullYear() === new Date().getFullYear() ? timeFmt.format(d) : `${timeFmt.format(d)}, ${d.getFullYear()}` })));
    }, true],
    ["dist", "Distance", (r) => el("td", { class: "right" }, el("span", { class: "big", text: dist(r.distance_km) }), ` ${distUnit()}`), true],
    ["time", "Moving", (r) => td(dur(r.moving_time_s))],
    ["climb", "Climb", (r) => td(`${elev(r.ascent_m)} ${elevUnit()}`)],
    ["speed", "Avg speed", (r) => td(`${speed(r.avg_speed_kmh)} ${speedUnit()}`)],
    ["batt", "Battery", battCell, true],
    ["drain", `% / ${distUnit()}`, (r) => td(r.battery_pct_per_km == null ? "—" : num(units === "mi" ? r.battery_pct_per_km * KM_PER_MI : r.battery_pct_per_km, 1)), true],
    [["rider", "motor"], "Power", powerCell],
    ["hr", "Avg HR", hrCell],
    ["maxhr", "Max HR", (r) => td(num(r.max_heart_rate))],
  ];
  const sortHead = (th, key, label) => {
    const target = el("span", { class: `sk ${key === rideSort ? "active" : ""}`, text: label, tabindex: 0, role: "button", "aria-label": `Sort by ${label}` });
    target.append(el("span", { class: "arr", "aria-hidden": "true", text: key === rideSort ? (rideDir < 0 ? " ▼" : " ▲") : " ↕" }));
    target.addEventListener("click", (e) => { e.stopPropagation(); setSort(key); });
    target.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); setSort(key); } });
    th.append(target);
  };
  const thead = el("thead", {}, el("tr", {}, cols.map(([key, label, , core], i) => {
    const th = el("th", { class: `${i ? "right" : ""} ${core ? "" : "opt"}` });
    if (!sortable) { th.textContent = label; return th; }
    if (Array.isArray(key)) {
      // Two sort keys in one column: you / motor.
      sortHead(th, key[0], "Rider"); th.append(" / "); sortHead(th, key[1], "Motor");
      return th;
    }
    sortHead(th, key, label);
    if (key === rideSort) th.setAttribute("aria-sort", rideDir < 0 ? "descending" : "ascending");
    return th;
  })));

  const tbody = el("tbody", {});
  const open = (r) => { location.hash = `#/ride/${r.id}`; };
  // Grouped: months stay newest-first; the chosen sort applies within each month.
  const groups = sortable && rideGroup
    ? groupByMonth([...rides].sort(RIDE_SORTS.date)).map((g) => ({ ...g, rides: g.rides.sort(cmp) }))
    : [{ month: null, rides: limit ? sorted.slice(0, limit) : sorted }];
  for (const g of groups) {
    if (g.month) {
      const gids = g.rides.map((r) => r.id);
      const d = g.rides.reduce((a, r) => a + r.distance_km, 0);
      const mv = g.rides.reduce((a, r) => a + (r.moving_time_s || 0), 0);
      const cl = g.rides.reduce((a, r) => a + (r.ascent_m || 0), 0);
      const buRides = g.rides.filter((r) => r.battery_start != null && r.battery_end != null);
      const bu = buRides.reduce((a, r) => a + battUse(r), 0);
      const z = zones ? dominantZone(gids, zones) : null;
      tbody.append(el("tr", { class: "msub" },
        el("td", { class: "mname", text: g.month }),
        el("td", { class: "right", text: `${dist(d, 0)} ${distUnit()}` }),
        el("td", { class: "right", text: dur(mv) }),
        el("td", { class: "right", text: `${elev(cl)} ${elevUnit()}` }),
        el("td", { class: "right", text: `${g.rides.length} ${g.rides.length === 1 ? "ride" : "rides"}` }),
        el("td", { class: "right", text: buRides.length ? `${num(bu)}% used` : "—" }),
        el("td", { class: "right", text: (() => {
          const rs = g.rides.filter((r) => r.battery_pct_per_km != null);
          const km = rs.reduce((x, r) => x + r.distance_km, 0);
          const used = rs.reduce((x, r) => x + battUse(r), 0);
          return km > 0 ? num(used / toUnitDist(km), 1) : "—";
        })() }),
        el("td", {}),
        el("td", { class: "right" }, el("span", { class: "hrz" },
          el("span", { class: "zdot", style: `background:${zoneVar(z)}` }), ` ${zoneName(z)}`)),
        el("td", {})));
      tbody.lastChild.querySelectorAll("td").forEach((cell, i) => { if (!cols[i]?.[3]) cell.classList.add("opt"); });
    }
    for (const r of g.rides) {
      tbody.append(el("tr", {
        tabindex: 0, role: "link", "aria-label": `Open ride of ${shortDate.format(new Date(r.start))}, ${dist(r.distance_km)} ${distUnit()}`,
        onclick: () => open(r),
        onkeydown: (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); open(r); } },
      }, cols.map((c) => { const cell = c[2](r); if (!c[3]) cell.classList.add("opt"); return cell; })));
    }
  }
  return el("div", { class: "scroll" }, el("table", { class: "ridetbl" }, thead, tbody));
}

// Rides view: Table (sortable, optional month subtotals) or Calendar.
function ridesSection(rides, zones) {
  const views = [["table", "Table"], ["calendar", "Calendar"]];
  const seg = el("div", { class: "seg", role: "group", "aria-label": "Rides view" },
    views.map(([k, label]) => el("button", {
      type: "button", "aria-pressed": String(rideView === k), text: label,
      onclick: () => { rideView = k; store.set("avinox-rview", k); render(); },
    })));
  const tools = rideView === "table"
    ? [rideGroup && rideSort !== "date" ? el("span", { class: "note", text: "Sorted within each month." }) : null,
      powerKey(),
      el("button", {
        type: "button", class: "gbtn", "aria-pressed": String(rideGroup),
        text: "Month subtotals",
        onclick: toggleGroup,
      }),
      el("button", {
        type: "button", class: "gbtn", "aria-pressed": String(showShort),
        text: `Rides under ${units === "mi" ? "0.5 mi" : "0.8 km"}`,
        title: `Rides under ${units === "mi" ? "0.5 mi" : "0.8 km"} are hidden unless this is on.`,
        onclick: () => { showShort = !showShort; store.set("avinox-short", showShort ? "1" : "0"); render(); },
      })]
    : [el("span", { class: "note", text: "Day color is that ride's average heart-rate zone." })];
  const body = rideView === "calendar" ? ridesCalendar(rides, zones)
    : rides.length ? el("div", { class: "card", style: "padding:4px 6px" }, ridesTable(rides, zones))
      : el("div", { class: "card empty", text: "No rides in this range." });
  return el("section", {}, el("div", { class: "section-head" }, el("div", { class: "rtools" }, ...tools.filter(Boolean)), seg), body);
}

async function renderRides() {
  const { rides: all, zones } = await loadAll();
  const rides = all.filter(inRange);
  setTools(periodPills());
  const km = rides.reduce((a, r) => a + r.distance_km, 0), mv = rides.reduce((a, r) => a + (r.moving_time_s || 0), 0);
  document.getElementById("sub").textContent =
    `${rides.length} ${rides.length === 1 ? "ride" : "rides"}, ${dist(km, 0)} ${distUnit()}, ${hours(mv)} h moving, ${rangeWord()}`;
  view.replaceChildren(ridesSection(rides, zones));
}

// One small Monday-first calendar per month that has rides, newest first.
// A ride day is coloured by its avg-HR zone (the longest ride, if several).
function ridesCalendar(rides, zones) {
  const months = groupByMonth([...rides].sort(RIDE_SORTS.date));
  if (!months.length) return el("div", { class: "card empty", text: "No rides in this range." });
  const bounds = zones ? zones.bounds : null;
  return el("div", { class: "months" }, months.map((g) => {
    const d0 = new Date(g.rides[0].start), y = d0.getFullYear(), m = d0.getMonth();
    const lead = (new Date(y, m, 1).getDay() + 6) % 7, days = new Date(y, m + 1, 0).getDate();
    const perDay = {};
    for (const r of g.rides) (perDay[new Date(r.start).getDate()] ||= []).push(r);
    const cells = ["M", "T", "W", "T", "F", "S", "S"].map((x) => el("div", { class: "dow", text: x }));
    for (let i = 0; i < lead; i++) cells.push(el("div", {}));
    for (let dd = 1; dd <= days; dd++) {
      const rs = perDay[dd];
      if (!rs) { cells.push(el("div", { class: "d", text: String(dd) })); continue; }
      const top = rs.reduce((a, r) => (a.distance_km >= r.distance_km ? a : r));
      const z = hrZone(top.avg_heart_rate, bounds);
      const label = rs.map((r) => `${timeFmt.format(new Date(r.start))} · ${dist(r.distance_km)} ${distUnit()} · ${r.avg_heart_rate ?? "—"} bpm`).join("\n");
      cells.push(el("button", {
        type: "button", class: "d on", title: label, "aria-label": `${shortDate.format(new Date(top.start))}: ${label}`,
        style: `background:${zoneVar(z)};color:var(--zi${z == null ? 0 : z + 1})`,
        onclick: () => { location.hash = `#/ride/${top.id}`; },
      }, String(dd), rs.length > 1 ? el("span", { class: "two", text: `×${rs.length}` }) : null));
    }
    const d = g.rides.reduce((a, r) => a + r.distance_km, 0);
    const mv = g.rides.reduce((a, r) => a + (r.moving_time_s || 0), 0);
    const z = zones ? dominantZone(g.rides.map((r) => r.id), zones) : null;
    return el("div", { class: "card mon" },
      el("div", { class: "mt" }, el("b", { text: g.month }),
        el("span", { text: `${g.rides.length} ${g.rides.length === 1 ? "ride" : "rides"}` })),
      el("div", { class: "cal" }, cells),
      el("div", { class: "ms" },
        el("span", { text: `${dist(d, 0)} ${distUnit()}` }), el("span", { text: dur(mv) }),
        el("span", { class: "hrz" }, el("span", { class: "zdot", style: `background:${zoneVar(z)}` }), ` ${zoneName(z)}`)));
  }));
}

// ---------- one ride ----------
let rideCharts = [];
let rideX = store.get("avinox-ridex", "time"); // chart x axis: "time" | "dist"
function avgOf(arr) {
  const v = arr.filter((x) => x != null);
  return v.length ? v.reduce((a, b) => a + b, 0) / v.length : null;
}
// Centered moving average over `w` samples (~seconds); gaps stay gaps.
function smooth(arr, w = 15) {
  const h = Math.floor(w / 2);
  return arr.map((v, i) => {
    if (v == null) return null;
    let sum = 0, n = 0;
    for (let j = Math.max(0, i - h); j <= Math.min(arr.length - 1, i + h); j++) {
      if (arr[j] != null) { sum += arr[j]; n++; }
    }
    return n ? sum / n : null;
  });
}
const minFmt = (m) => { const h = Math.floor(m / 60), mm = Math.floor(m % 60); return `${h}:${String(mm).padStart(2, "0")}`; };

function stripCell(label, value, unit, foot, color) {
  return el("div", {}, el("span", { class: "lbl", text: label }),
    el("span", { class: "num", style: color ? `color:${color}` : null }, value, unit ? el("span", { class: "unit", text: unit }) : null),
    foot ? el("small", { text: foot }) : null);
}

async function renderRide(id) {
  const [r, zones] = await Promise.all([
    api(`/api/rides/${encodeURIComponent(id)}`),
    loadAll().then((c) => c.zones),
  ]);
  // The ride may arrive after the user has navigated elsewhere (e.g. to
  // Suspension); drawing it then would put the ride's header and crumb on
  // the other page.
  const cur = location.hash.match(/^#\/ride\/(\d+)/);
  if (!cur || cur[1] !== String(id)) return;
  rideCharts.forEach((u) => u.destroy());
  rideCharts = [];
  const S = r.series;
  const has = (arr) => arr.some((v) => v != null && v !== 0);
  const t0 = S.t[0] || 0;
  const mins = S.t.map((t) => (t - t0) / 60); // minutes since start
  const conv = {
    speed: (v) => (v == null ? null : units === "mi" ? v / KM_PER_MI : v),
    elev: (v) => (v == null ? null : units === "mi" ? v / M_PER_FT : v),
    temp: (v) => (v == null ? null : units === "mi" ? v * 9 / 5 + 32 : v),
  };
  // Distance axis: the running total, carried over gaps so it never steps back.
  let runKm = 0;
  const distAxis = S.distance_km.map((v) => { if (v != null && v > runKm) runKm = v; return toUnitDist(runKm); });
  const byDist = rideX === "dist" && has(S.distance_km);
  const xs = byDist ? distAxis : mins;
  const xFmt = byDist ? (v) => num(v, 1) : minFmt;

  // Page header: title, crumb, x-axis pills.
  document.getElementById("title").textContent = when(r.start);
  document.getElementById("sub").textContent =
    `${dur(r.duration_s)} elapsed`;
  document.getElementById("crumb").hidden = false;
  setTools(el("div", { class: "pills", role: "group", "aria-label": "Chart x axis" },
    [["time", "Time"], ["dist", "Distance"]].map(([k, label]) => el("button", {
      type: "button", "aria-pressed": String((k === "dist") === byDist), text: label,
      disabled: k === "dist" && !has(S.distance_km) ? true : null,
      onclick: () => { rideX = k; store.set("avinox-ridex", k); render(); },
    }))));

  const tempAvg = avgOf(S.temperature_c);
  // Battery drain per distance in the chosen unit (the API sends % per km).
  const perUnit = (v) => (v == null ? null : units === "mi" ? v * KM_PER_MI : v);
  const drainS = (S.battery_drain_pct_per_km || []).map(perUnit);
  const drainUnit = `%/${distUnit()}`;
  // Five numbers that say what the ride was; the rest sit on one quieter line.
  const rideDrain = perUnit(r.battery_pct_per_km);
  const strip = el("div", { class: "wstrip" },
    stripCell("Distance", dist(r.distance_km), distUnit(), `${dur(r.moving_time_s)} moving`),
    stripCell("Climb", elev(r.ascent_m), elevUnit(), `${elev(r.descent_m)} ${elevUnit()} down`),
    stripCell("Battery", r.battery_start == null || r.battery_end == null ? "—" : `${r.battery_start}→${r.battery_end}`, "%",
      r.battery_start == null || r.battery_end == null ? "" : `${battUse(r)}% used`,
      r.battery_end != null && r.battery_end <= 20 ? "var(--crit)" : null),
    stripCell(`Battery per ${distUnit()}`, num(rideDrain, 1), "%", "whole ride", "var(--drain)"),
    stripCell("Power, rider and motor", el("span", {},
      el("span", { style: "color:var(--you)", text: num(r.avg_rider_power_w) }),
      el("span", { class: "unit", text: "/" }),
      el("span", { style: "color:var(--motor)", text: num(r.avg_motor_power_w) })), "W",
      `max ${num(r.max_rider_power_w)} / ${num(r.max_motor_power_w)} W`));
  const sub = (label, value, extra) => el("span", {}, `${label} `, el("b", { class: "num" }, value), extra ? ` ${extra}` : "");
  const strip2 = el("p", { class: "wsub" },
    r.avg_speed_kmh == null ? sub("Average speed", "—", null)
      : sub("Average speed", `${speed(r.avg_speed_kmh)} ${speedUnit()}`, `(max ${speed(r.max_speed_kmh)})`),
    sub("Heart rate", r.avg_heart_rate != null ? `${num(r.avg_heart_rate)} bpm` : "—", r.max_heart_rate ? `(max ${r.max_heart_rate})` : null),
    sub("Cadence", r.avg_cadence == null ? "—" : `${num(r.avg_cadence)} rpm`, null),
    sub("Rider energy", r.rider_energy_kj == null ? "—" : `${num(r.rider_energy_kj)} kJ`, null),
    tempAvg == null ? sub("Temperature", "—", null)
      : sub("Temperature", `${temp(tempAvg, 1)} ${tempUnit()}`, "average"));

  // Map column: the map with a readout of the cursor moment, then the route colour modes.
  const mapBox = el("div", { id: "map", role: "img", "aria-label": "Ride route map" });
  const readout = el("div", { class: "readout", "aria-live": "off" });
  const routeModes = [["plain", "Plain"], ["speed", "Speed"], ["hr", "Heart rate"], ["rider", "Rider power"], ["motor", "Motor"], ["assist", "Assist"], ["gear", "Gear"], ["drain", "Battery drain"]];
  let routeMode = store.get("avinox-route", "plain");
  if (!routeModes.some(([k]) => k === routeMode)) routeMode = "plain";
  const routeLegend = el("div");
  const routeButtons = el("div", { class: "pills", role: "group", "aria-label": "Route color" },
    routeModes.map(([k, label]) => el("button", {
      type: "button", "data-mode": k, "aria-pressed": String(k === routeMode), text: label,
      onclick: () => {
        routeMode = k; store.set("avinox-route", k);
        for (const b of routeButtons.querySelectorAll("button")) b.setAttribute("aria-pressed", String(b.dataset.mode === k));
        drawRoute();
      },
    })));
  const mapCol = el("div", { class: "mapcol" }, r.track.length
    ? [el("div", { class: "wmap" }, mapBox, readout),
      el("div", { class: "routebar" }, el("span", { class: "lbl", text: "Color route by" }), routeButtons), routeLegend]
    : el("div", { class: "card empty", text: "No GPS track in this ride." }));

  // One chart stack, one cursor: every row reads out the same moment.
  const speedS = smooth(S.speed_kmh.map(conv.speed));
  const riderS = smooth(S.rider_power_w, 30), motorS = smooth(S.motor_power_w, 30);
  const cadS = smooth(S.cadence);
  const gearS = (S.gear || []).map((g) => (g > 0 ? g : null));
  const gears = gearRows(gearS, S.speed_kmh);
  const mainGear = gears.length ? gears.reduce((a, b) => (b.seconds > a.seconds ? b : a)).label.slice(5) : "—";
  const altS = S.altitude_m.map(conv.elev);
  const tempS = S.temperature_c.map(conv.temp);
  const fx = (v, d = 0) => (v == null ? "—" : num(v, d));
  const defs = [
    { key: "assist", name: "Assist", ribbon: true, skip: !S.assist.some((v) => v != null), empty: "No assist data." },
    { key: "speed", name: "Speed", unit: speedUnit(), sub: "15-s avg", series: [{ data: speedS, color: css("--accent"), fill: true }],
      read: (i) => fx(speedS[i], 1), idle: [speed(r.avg_speed_kmh), "avg moving"] },
    { key: "power", name: "Power", unit: "W", sub: "30-s avg", nameHtml: true,
      // Motor first so your line draws on top of it.
      series: [{ data: motorS, color: css("--motor"), fill: true }, { data: riderS, color: css("--you"), fill: true }],
      read: (i) => [el("span", { class: "y", text: fx(riderS[i]) }), el("small", {}, el("span", { class: "m", text: fx(motorS[i]) }), " motor")],
      idle: [el("span", { class: "y", text: num(r.avg_rider_power_w) }), el("small", {}, el("span", { class: "m", text: num(r.avg_motor_power_w) }), " motor avg")] },
    { key: "hr", name: "Heart rate", unit: "bpm", zones: true, series: [{ data: S.heart_rate, color: css("--hr") }],
      skip: !has(S.heart_rate), empty: "No heart-rate data on this ride.", read: (i) => fx(S.heart_rate[i]), idle: [num(r.avg_heart_rate), "avg"] },
    { key: "cad", name: "Cadence", unit: "rpm", sub: "15-s avg", series: [{ data: cadS, color: css("--ink2") }], read: (i) => fx(cadS[i]), idle: [num(r.avg_cadence), "avg pedaling"] },
    { key: "gear", name: "Gear", unit: "", bars: true, series: [{ data: gearS, color: css("--gear") }],
      skip: !has(gearS), empty: "No gear data on this ride.", read: (i) => fx(gearS[i]), idle: [mainGear, "most used"] },
    { key: "alt", name: "Elevation", unit: elevUnit(), series: [{ data: altS, color: css("--alt"), fill: true }], read: (i) => fx(altS[i]), idle: [(() => { const hi = extent(altS)[1]; return hi > -Infinity ? fx(hi, 0) : "—"; })(), "highest"] },
    { key: "batt", name: "Battery", unit: "%", series: [{ data: S.battery_pct, color: css("--accent") }], read: (i) => fx(S.battery_pct[i]), idle: [r.battery_end == null ? "—" : String(r.battery_end), "at the end"] },
    { key: "drain", name: "Battery drain", unit: drainUnit, sub: "over 3% steps", series: [{ data: drainS, color: css("--drain"), fill: true }],
      skip: !has(drainS), empty: "No battery steps to measure on this ride.",
      read: (i) => fx(drainS[i], 1), idle: [num(perUnit(r.battery_pct_per_km), 1), "whole ride"] },
    { key: "temp", name: "Temp", unit: tempUnit(), sub: "bike sensor", series: [{ data: tempS, color: css("--warn") }],
      skip: !has(S.temperature_c), empty: "No temperature readings on this ride.", read: (i) => fx(tempS[i], 1), idle: [temp(tempAvg, 1), "avg"] },
  ];
  const stack = el("div", { class: "card stack" });
  for (const def of defs) {
    def.v = el("div", { class: "v", text: "—" });
    def.holder = el("div", { class: "holder" });
    const nm = def.key === "power"
      ? el("div", { class: "n" }, el("span", { style: "color:var(--you)", text: "Rider" }), " / ", el("span", { style: "color:var(--motor)", text: "Motor" }), el("small", { text: `W, ${def.sub}` }))
      : el("div", { class: "n" }, def.name, el("small", { text: [def.unit, def.sub].filter(Boolean).join(", ") }));
    if (def.skip) def.holder.textContent = def.empty;
    def.row = el("div", { class: `tr${def.skip ? " empty-row" : ""}` }, nm, def.holder, def.skip ? el("div") : def.v);
    stack.append(def.row);
  }
  const axisV = el("div", { class: "v", text: "" });
  stack.append(el("div", { class: "tr axisrow" }, el("div", { class: "n", text: byDist ? distUnit() : "h:mm" }), el("div"), axisV));

  const bottom = el("section", { class: "grid charts" });
  if (zones && zones.hr_max && has(S.heart_rate)) {
    bottom.append(panel("Time in heart-rate zones", `max ${zones.hr_max} bpm`,
      shareBlock(zoneRows(zonesOf(S.heart_rate, zones.bounds), zones.bounds), { aria: "Time in heart-rate zones", emptyText: "No heart-rate data." })));
  }
  bottom.append(panel("Assist level", "share of moving time", assistBlock(r.assist_seconds, "No moving time on this ride.")));
  if (gears.length) {
    bottom.append(panel("Time in gear", "share of moving time",
      shareBlock(gears, { aria: "Moving time by gear", emptyText: "No gear data.", timeWord: "moving" })));
  }
  bottom.append(drainPanel());
  // Fills in when the phone has compared the ride with the earlier ones; the page does not wait for it.
  const insightBox = el("section", { class: "card insights", "aria-label": "Ride insights" },
    el("h3", { text: "Ride insights" }), el("p", { class: "note", text: "Comparing with earlier rides" }));
  view.replaceChildren(strip, strip2, insightBox, el("div", { class: "rgrid" }, mapCol, stack),
    el("p", { class: "note", style: "margin:8px 0 0", text: "Move the pointer over the charts: every row reads out the same moment and the dot follows on the map. Drag across a chart to zoom, double-click to reset." }),
    bottom);

  // Map
  let marker = null, map = null, routeLayer = null, routeRenderer = null;
  let touched = false; // the viewer (or a stretch click) has moved the map
  if (r.track.length) {
    map = L.map(mapBox, { scrollWheelZoom: true, zoomSnap: 0.25, wheelPxPerZoomLevel: 90, zoomControl: false });
    L.control.zoom({ position: "topright" }).addTo(map);
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      maxZoom: 19, attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
    }).addTo(map);
    // Canvas: a colored route is thousands of short lines.
    routeRenderer = L.canvas({ padding: 0.5 });
    // A soft dark casing lifts light shades off a light map and dark
    // shades off the dark one.
    L.polyline(r.track, { color: "#000000", weight: 7, opacity: theme === "dark" ? 0.55 : 0.22, renderer: routeRenderer, interactive: false }).addTo(map);
    // An invisible full route keeps the bounds; the colored runs draw on top.
    const line = L.polyline(r.track, { opacity: 0, weight: 1 }).addTo(map);
    routeLayer = L.layerGroup().addTo(map);
    L.circleMarker(r.track[0], { radius: 5, color: css("--panel"), weight: 2, fillColor: css("--accent"), fillOpacity: 1 }).bindTooltip("Start").addTo(map);
    L.circleMarker(r.track.at(-1), { radius: 5, color: css("--panel"), weight: 2, fillColor: css("--ink"), fillOpacity: 1 }).bindTooltip("End").addTo(map);
    // Fit whenever the box changes size, until the viewer zooms or drags:
    // it only gets its final size after the page lays out.
    for (const ev of ["wheel", "pointerdown", "touchstart", "keydown"]) {
      mapBox.addEventListener(ev, () => { touched = true; }, { passive: true });
    }
    const fit = () => {
      map.invalidateSize();
      if (!touched) map.fitBounds(line.getBounds(), { padding: [20, 20] });
    };
    fit();
    new ResizeObserver(fit).observe(mapBox);
    marker = L.circleMarker(r.track[0], { radius: 7, color: css("--ink"), weight: 2.5, fillColor: css("--motor"), fillOpacity: 1, interactive: false });
  }

  // Route coloring, the way Strava and Garmin do it: a smooth gradient in one
  // hue per metric (light = low, dark = high; reversed on the dark map so
  // high is always the most prominent), scaled to this ride's own 5th-95th
  // percentile so a stop or a spike doesn't flatten the rest. Speed is mint,
  // your power blue, motor power orange, heart rate red — the chart colours.
  // Assist level is a state, not a quantity, so it keeps one color per level.
  const RAMPS = {
    light: {
      speed: ["#b9e6d4", "#0e8a5f", "#053d29"],
      hr: ["#f3b4af", "#e34948", "#7a1414"],
      rider: ["#b7d3f6", "#2a6fd6", "#0d366b"],
      motor: ["#f8cdb7", "#e0621f", "#8a3210"],
      drain: ["#f3e3a2", "#c49a00", "#5e4400"],
      gear: GEAR_RAMP.light,
    },
    dark: {
      speed: ["#1f5f49", "#4fd6a0", "#d6f7e9"],
      hr: ["#a33a3a", "#e66767", "#fbd0cc"],
      rider: ["#2a5fa8", "#7cb8ff", "#dbeaff"],
      motor: ["#a8481c", "#ff8a3d", "#ffd9c0"],
      drain: ["#6b5714", "#e9c84a", "#fff3c4"],
      gear: GEAR_RAMP.dark,
    },
  };
  const STEPS = 32; // quantized so neighbours of one shade merge into one line

  function routeSpec(mode) {
    if (mode === "assist") {
      const lv = (c) => css(assistColor(c).slice(4, -1));
      const present = [...new Set(S.assist.filter((v) => v != null))].sort((a, b) => a - b);
      return {
        values: S.assist, cls: (v) => (v == null ? null : v), color: lv,
        legend: () => el("ul", { class: "legend" }, present.map((v) =>
          el("li", {}, el("span", { class: "key line", style: `background:${lv(v)};height:4px` }), assistName(String(v))))),
      };
    }
    const src = {
      speed: [speedS, speedUnit(), "slower", "faster", 1],
      hr: [S.heart_rate, "bpm", "lower", "higher", 0],
      rider: [riderS, "W", "less", "more", 0],
      motor: [motorS, "W", "less", "more", 0],
      gear: [gearS, "", "easier", "harder", 0],
      drain: [drainS, drainUnit, "lower", "higher", 1],
    }[mode];
    if (!src || !has(src[0])) return null;
    const [values, unit, loWord, hiWord, d] = src;
    // Speed and power: moving samples only; heart rate: every reading.
    const live = values.filter((v) => v != null && (mode === "hr" || v > 0)).sort((x, y) => x - y);
    // Gears are real steps, so their scale runs from the lowest to the highest one used.
    const cut = mode === "gear" ? 0 : 0.05;
    const lo = live[Math.floor(live.length * cut)], hi = live[Math.min(live.length - 1, Math.floor(live.length * (1 - cut)))];
    const span = Math.max(hi - lo, 1e-6);
    const stops = RAMPS[theme === "dark" ? "dark" : "light"][mode];
    const colors = Array.from({ length: STEPS }, (_, i) => mixOklab(stops, i / (STEPS - 1)));
    return {
      values,
      cls: (v) => (v == null ? null : Math.round(Math.max(0, Math.min(1, (v - lo) / span)) * (STEPS - 1))),
      color: (c) => colors[c],
      legend: () => el("div", { class: "scale" },
        el("span", { class: "v", text: `${num(lo, d)} ${unit}` }),
        el("span", { class: "bar", role: "img", "aria-label": `${loWord} to ${hiWord}`, style: `background:linear-gradient(90deg, ${colors.join(",")})` }),
        el("span", { class: "v", text: `${num(hi, d)} ${unit}` }),
        el("span", { class: "note", text: (mode === "gear" ? "lowest → highest gear used on this ride; grey = no gear data" : `${loWord} → ${hiWord}, this ride's 5th–95th percentile`) +
          (mode === "drain" ? ". Measured between the 1% steps of the battery reading; grey = before the first or after the last step." : "") })),
    };
  }

  function drawRoute() {
    if (!routeLayer) return;
    routeLayer.clearLayers();
    routeLegend.replaceChildren();
    const spec = routeMode === "plain" ? null : routeSpec(routeMode);
    if (!spec) {
      L.polyline(r.track, { color: css("--accent"), weight: 4, opacity: 1, renderer: routeRenderer }).addTo(routeLayer);
      if (routeMode !== "plain") routeLegend.append(el("p", { class: "note", text: "Not recorded on this ride." }));
      return;
    }
    // Unmeasured parts (no reading there) stay visible as a thin grey line.
    L.polyline(r.track, { color: css("--mute"), weight: 2.5, opacity: 0.8, renderer: routeRenderer, interactive: false }).addTo(routeLayer);
    // Join consecutive points of one shade into one line; each run starts at
    // the previous run's last point so the line has no gaps.
    let run = [], runCls = null, prev = null;
    const flush = () => {
      if (run.length > 1 && runCls != null) {
        L.polyline(run, { color: spec.color(runCls), weight: 4, opacity: 1, lineCap: "round", lineJoin: "round", renderer: routeRenderer, interactive: false }).addTo(routeLayer);
      }
    };
    for (let i = 0; i < S.lat.length; i++) {
      if (S.lat[i] == null || S.lon[i] == null) continue;
      const pt = [S.lat[i], S.lon[i]];
      const c = spec.cls(spec.values[i]);
      if (c !== runCls) { flush(); run = prev ? [prev] : []; runCls = c; }
      run.push(pt);
      prev = pt;
    }
    flush();
    routeLegend.append(spec.legend());
  }

  // Battery use by stretch: the ~1 mi stretches with the highest and lowest use.
  // Hover (or focus) one to outline it on the map; click to zoom to it.
  let hlLayer = null;
  function highlight(x) {
    if (hlLayer) { hlLayer.remove(); hlLayer = null; }
    if (!x || !map) return null;
    const pts = [];
    for (let i = x.i0; i <= x.i1; i++) if (S.lat[i] != null && S.lon[i] != null) pts.push([S.lat[i], S.lon[i]]);
    if (pts.length < 2) return null;
    hlLayer = L.layerGroup([
      L.polyline(pts, { color: "#000000", weight: 11, opacity: 0.7, interactive: false }),
      L.polyline(pts, { color: css("--ink"), weight: 5, opacity: 1, interactive: false }),
    ]).addTo(map);
    return L.latLngBounds(pts);
  }
  // The parts of a picked insight, under the colored route.
  let markLayer = null;
  function outline(parts) {
    if (markLayer) { markLayer.remove(); markLayer = null; }
    if (!map || !parts.length) return;
    markLayer = L.layerGroup(parts.map(([a, b]) => {
      const pts = [];
      for (let i = a; i <= b; i++) if (S.lat[i] != null && S.lon[i] != null) pts.push([S.lat[i], S.lon[i]]);
      return pts.length > 1 ? L.polyline(pts, { color: css("--ink"), weight: 11, opacity: 0.85, interactive: false, renderer: routeRenderer }) : null;
    }).filter(Boolean)).addTo(map);
    drawRoute(); // the route itself stays on top
  }
  function drainPanel() {
    const st = ((r.drain && r.drain.stretches) || []).filter((x) => x.pct_per_km != null);
    const aside = `About 1 ${distUnit()} each, ±1% per stretch`;
    if (st.length < 2) {
      return panel("Battery use by stretch", aside, el("p", { class: "note", text: "Too few 1% battery steps on this ride to compare stretches." }));
    }
    const byRate = [...st].sort((a, b) => b.pct_per_km - a.pct_per_km);
    const nHungry = Math.min(3, Math.ceil(st.length / 2));
    const hungry = byRate.slice(0, nHungry);
    const thrifty = byRate.slice(nHungry).reverse().slice(0, 3);
    const row = (x) => {
      const g = x.avg_gradient_pct;
      const bits = [
        `${x.drop_pct}% used`,
        g == null ? null : `${g > 0 ? "+" : ""}${num(g, 1)}% grade`,
        x.main_assist == null ? null : assistName(x.main_assist),
        x.avg_motor_w == null ? null : `motor ${num(x.avg_motor_w)} W`,
        x.avg_rider_w == null ? null : `rider ${num(x.avg_rider_w)} W`,
      ].filter(Boolean);
      const li = el("li", {
        tabindex: "0", role: "button",
        "aria-label": `${num(perUnit(x.pct_per_km), 1)} ${drainUnit} from ${dist(x.km0)} to ${dist(x.km1)} ${distUnit()}`,
        onmouseenter: () => highlight(x), onfocus: () => highlight(x),
        onmouseleave: () => highlight(null), onblur: () => highlight(null),
        onclick: () => {
          const b = highlight(x);
          if (b) { touched = true; map.fitBounds(b, { padding: [40, 40], maxZoom: 16 }); }
          if (rideCharts[0]) rideCharts[0].setScale("x", { min: xs[x.i0], max: xs[x.i1] });
        },
        onkeydown: (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); li.click(); } },
      },
        el("span", { class: "r" }, num(perUnit(x.pct_per_km), 1), el("small", { text: drainUnit })),
        el("span", { class: "w", text: `${dist(x.km0)}–${dist(x.km1)} ${distUnit()}, ${minFmt(x.t0 / 60)}–${minFmt(x.t1 / 60)}` }),
        el("span", { class: "d", text: bits.join(", ") }));
      return li;
    };
    const card = panel("Battery use by stretch", aside,
      el("div", { class: "drainlist" },
        el("div", {}, el("h3", { text: "Highest use" }), el("ol", {}, hungry.map(row))),
        el("div", {}, el("h3", { text: "Lowest use" }), el("ol", {}, thrifty.map(row)))),
      el("p", { class: "note", style: "margin:8px 0 0", text: "Hover a stretch to see it on the map; click to zoom the map and charts to it. Double-click a chart to reset." }));
    card.classList.add("drainwide");
    return card;
  }

  const as = r.assist_seconds || {};
  const mainAssist = Object.keys(as).sort((a, b) => as[b] - as[a])[0] ?? null;
  // Cursor: one moment for every row, the map readout and the map dot.
  let lastIdx = -1;
  const chip = (k, v, color) => el("span", {}, color ? el("span", { style: `color:${color}`, text: k }) : k, el("b", { text: v }));
  function onCursor(i) {
    if (i === lastIdx) return;
    lastIdx = i;
    const on = i != null && i >= 0;
    for (const def of defs) {
      if (def.skip) continue;
      if (def.ribbon) {
        const a = on ? S.assist[i] : mainAssist;
        def.v.replaceChildren(a == null ? "—" : el("span", { class: "hrz" }, el("span", { class: "zdot", style: `background:${assistColor(a)}` }), assistName(a)));
        def.v.style.fontSize = "14px";
        continue;
      }
      // Idle: the ride's own figure (average, highest, end), labelled.
      const out = on ? def.read(i) : def.idle && typeof def.idle[1] === "string" && !def.idle[0]?.nodeType
        ? [def.idle[0], el("small", { text: def.idle[1] })] : def.idle || "—";
      def.v.replaceChildren(...(Array.isArray(out) ? out : [out]));
    }
    axisV.textContent = on ? (byDist ? `${num(distAxis[i], 2)}` : minFmt(mins[i])) : "";
    if (!on) {
      readout.replaceChildren();
      if (marker && map && map.hasLayer(marker)) marker.remove();
      return;
    }
    readout.replaceChildren(...[
      chip("", minFmt(mins[i])),
      chip("", `${num(distAxis[i], 2)} ${distUnit()}`),
      chip("", `${fx(speedS[i], 1)} ${speedUnit()}`),
      chip("Rider", fx(riderS[i]), "var(--you)"),
      chip("Motor", fx(motorS[i]), "var(--motor)"),
      gearS[i] != null ? chip("Gear", fx(gearS[i])) : null,
      has(S.heart_rate) ? chip("Heart rate", fx(S.heart_rate[i])) : null,
      chip("Alt", `${fx(altS[i])} ${elevUnit()}`),
      drainS[i] != null ? chip("Battery drain", `${fx(drainS[i], 1)} ${drainUnit}`, "var(--drain)") : null,
    ].filter(Boolean));
    if (marker && S.lat[i] != null && S.lon[i] != null) {
      marker.setLatLng([S.lat[i], S.lon[i]]);
      if (!map.hasLayer(marker)) marker.addTo(map);
    }
  }

  // uPlot: every chart has the same y-axis width so the plots line up, one
  // cursor (sync), and zooming one chart zooms them all.
  const sync = uPlot.sync("ride");
  const Y_AXIS = 42;
  const axisFont = "500 10px " + css("--f-mono");
  const live = defs.filter((d) => !d.skip);
  let marks = []; // the parts of the ride a picked insight is about, as [first, last] sample
  const fadeRest = (u) => {
    if (!marks.length) return;
    const { ctx } = u, { left, top, width: w, height: h } = u.bbox;
    ctx.save();
    ctx.beginPath(); ctx.rect(left, top, w, h); ctx.clip();
    ctx.globalAlpha = 0.72;
    ctx.fillStyle = css("--panel");
    let from = left;
    for (const [a, b] of marks) {
      const x0 = u.valToPos(xs[a], "x", true), x1 = u.valToPos(xs[b], "x", true);
      if (x0 > from) ctx.fillRect(from, top, x0 - from, h);
      from = Math.max(from, x1, x0 + 2);
    }
    if (from < left + w) ctx.fillRect(from, top, left + w - from, h);
    ctx.restore();
  };
  const lastChart = live.at(-1);
  let zooming = false;
  const zoomAll = (src) => {
    if (zooming) return;
    zooming = true;
    const { min, max } = src.scales.x;
    for (const u of rideCharts) if (u !== src) u.setScale("x", { min, max });
    zooming = false;
  };
  for (const def of live) {
    const isLast = def === lastChart;
    const width = Math.max(200, def.holder.clientWidth);
    const xAxis = {
      show: isLast, stroke: css("--mute"), font: axisFont, size: 22, gap: 4,
      grid: { stroke: css("--line"), width: 1 }, ticks: { show: false }, values: (u, v) => v.map(xFmt),
    };
    const base = {
      width,
      padding: [6, 6, isLast ? 0 : 4, 0],
      legend: { show: false },
      cursor: { sync: { key: sync.key }, points: { size: 7, width: 2 }, y: false, drag: { x: true, y: false, setScale: true } },
      hooks: {
        setCursor: [(u) => onCursor(u.cursor.idx)],
        setScale: [(u, key) => { if (key === "x") zoomAll(u); }],
      },
    };
    let opts, data;
    if (def.ribbon) {
      // Assist level over time as a coloured strip (replaces a step chart).
      opts = {
        ...base,
        height: 22 + (isLast ? 22 : 0),
        scales: { x: { time: false }, y: { range: [0, 1] } },
        axes: [xAxis, { show: true, size: Y_AXIS, values: () => [], grid: { show: false }, ticks: { show: false }, stroke: "transparent" }],
        series: [{}, { stroke: "transparent", points: { show: false } }],
        hooks: {
          ...base.hooks,
          draw: [(u) => {
            const ctx = u.ctx, { left, top, width: bw, height: bh } = u.bbox;
            ctx.save();
            ctx.beginPath(); ctx.rect(left, top, bw, bh); ctx.clip();
            let i0 = 0;
            for (let i = 1; i <= xs.length; i++) {
              if (i < xs.length && S.assist[i] === S.assist[i0]) continue;
              const a = S.assist[i0];
              if (a != null) {
                const x0 = u.valToPos(xs[i0], "x", true), x1 = u.valToPos(xs[Math.min(i, xs.length - 1)], "x", true);
                ctx.fillStyle = css(assistColor(a).slice(4, -1));
                ctx.fillRect(x0, top + bh * 0.2, Math.max(1, x1 - x0), bh * 0.6);
              }
              i0 = i;
            }
            ctx.restore();
          }],
        },
      };
      data = [xs, S.assist.map(() => 0.5)];
    } else {
      opts = {
        ...base,
        height: 74 + (isLast ? 22 : 0),
        scales: { x: { time: false }, ...(def.bars ? { y: { range: (u, lo, hi) => [0, hi || 1] } } : {}) },
        axes: [xAxis, {
          stroke: css("--mute"), font: axisFont, size: Y_AXIS, gap: 4, space: 22,
          grid: { stroke: css("--line"), width: 1 }, ticks: { show: false },
        }],
        series: [{}, ...def.series.map((s) => ({
          stroke: s.color, width: 1.6, spanGaps: false,
          fill: s.fill ? `${s.color}22` : undefined,
          points: { show: false },
          ...(def.bars ? { paths: () => null } : {}),
        }))],
        hooks: {
          ...base.hooks,
          // Gear: a solid block from zero per unbroken stretch in one gear.
          draw: def.bars ? [(u) => {
            const ctx = u.ctx, { left, top, width: bw, height: bh } = u.bbox;
            const vals = def.series[0].data, [lo, hi] = extent(vals), shades = {};
            ctx.save();
            ctx.beginPath(); ctx.rect(left, top, bw, bh); ctx.clip();
            let i0 = 0;
            for (let i = 1; i <= vals.length; i++) {
              if (i < vals.length && vals[i] === vals[i0]) continue;
              const v = vals[i0];
              if (v != null) {
                const x0 = u.valToPos(xs[i0], "x", true), x1 = u.valToPos(xs[Math.min(i, vals.length - 1)], "x", true);
                const y = u.valToPos(v, "y", true);
                ctx.fillStyle = shades[v] ??= gearShade(v, lo, hi);
                // A run of only the last sample would start on the right edge; keep it visible.
                const w = Math.max(1, x1 - x0);
                ctx.fillRect(i === vals.length ? Math.min(x0, x1 - w) : x0, y, w, top + bh - y);
              }
              i0 = i;
            }
            ctx.restore();
          }] : [],
          // Faint zone bands behind the heart-rate line.
          drawClear: def.zones && zones && zones.hr_max ? [(u) => {
            const ctx = u.ctx, b = [0, ...zones.bounds, 400];
            ctx.save();
            const dpr = devicePixelRatio || 1;
            for (let z = 0; z < 5; z++) {
              const y0 = u.valToPos(b[z + 1], "y", true), y1 = u.valToPos(b[z], "y", true);
              const top = Math.max(u.bbox.top, Math.min(y0, y1)), bot = Math.min(u.bbox.top + u.bbox.height, Math.max(y0, y1));
              if (bot - top < 1) continue;
              ctx.globalAlpha = 0.2;
              ctx.fillStyle = css(`--z${z + 1}`);
              ctx.fillRect(u.bbox.left, top, u.bbox.width, bot - top);
              if (bot - top > 11 * dpr) { // label the band if it is tall enough
                ctx.globalAlpha = 1;
                ctx.fillStyle = css("--mute");
                ctx.font = `500 ${10 * dpr}px ${css("--f-mono")}`;
                ctx.textAlign = "right";
                ctx.textBaseline = "middle";
                ctx.fillText(`Z${z + 1}`, u.bbox.left + u.bbox.width - 6 * dpr, (top + bot) / 2);
              }
            }
            ctx.restore();
          }] : [],
        },
      };
      data = [xs, ...def.series.map((s) => s.data)];
    }
    opts.hooks.draw = [...(opts.hooks.draw || []), fadeRest];
    const u = new uPlot(opts, data, def.holder);
    sync.sub(u);
    rideCharts.push(u);
    def.u = u;
  }
  onCursor(null);
  drawRoute();

  // Ride insights: a click shows when in the ride a point was, on every chart and on the map.
  let picked = null;
  function pick(p) {
    picked = picked === p ? null : p;
    for (const b of insightBox.querySelectorAll(".insight")) b.setAttribute("aria-pressed", String(!!picked && b.dataset.key === picked.key));
    marks = picked ? picked.spans.map(([a, b]) => [S.t.findIndex((t) => t >= a), S.t.findLastIndex((t) => t <= b)]).filter(([a, b]) => a >= 0 && b > a) : [];
    for (const def of live) def.row.classList.toggle("on", !!picked && def.key === { hr: "hr", cadence: "cad", power: "power", assist: "assist", drain: "drain" }[picked.chart]);
    for (const u of rideCharts) u.redraw();
    if (picked && picked.chart === "drain" && routeMode !== "drain") routeButtons.querySelector('[data-mode="drain"]').click();
    outline(marks);
  }
  api(`/api/rides/${encodeURIComponent(id)}/insights?units=${units}`).then(({ points }) => {
    if (!points.length) return insightBox.remove();
    insightBox.replaceChildren(el("h3", { text: "Ride insights" }), el("div", { class: "insightcols" }, points.map((p) => insightPoint(p, () => pick(p)))));
  }).catch((e) => { console.error(e); insightBox.remove(); });
  new ResizeObserver(() => {
    for (const def of live) if (def.u) def.u.setSize({ width: Math.max(200, def.holder.clientWidth), height: def.u.height });
  }).observe(stack);
}

// ---------- ride insights ----------
// The figures and their texts come from the phone (ride/Insights.kt), the same as in the app.
const figureColor = (name) => (/^assist\d$/.test(name) ? assistColor(name.slice(6)) : `var(--${name})`);

function insightPoint(p, onClick) {
  const key = (color, text) => el("span", {}, el("span", { class: "key", style: `background:${color}` }), text);
  const body = [];
  if (p.band) {
    const b = p.band, at = (v) => Math.max(0, Math.min(100, (100 * (v - b.from)) / (b.to - b.from)));
    body.push(el("div", { class: "band" },
      el("i", { class: "usual", style: `left:${at(b.lo)}%;width:${Math.max(1.5, at(b.hi) - at(b.lo))}%` }),
      el("i", { class: "this", style: `left:${at(b.value)}%;background:${figureColor(b.color)}` })),
    el("div", { class: "keys" }, key(figureColor(b.color), b.this), key("var(--mute)", b.usual)));
  }
  if (p.bars) {
    const max = Math.max(1, ...p.bars.map((b) => b.value));
    body.push(el("div", { class: "ibars" }, p.bars.flatMap((b) => [el("span", { text: b.label }),
      el("span", { class: "track" }, el("i", { style: `width:${(100 * b.value) / max}%;background:${figureColor(b.color)}` })),
      el("span", { class: "num" }, b.value, el("span", { class: "unit", text: b.unit }))])));
  }
  if (p.split != null) {
    body.push(el("div", { class: "isplit" }, el("i", { style: `flex:${p.split};background:var(--you)` }), el("i", { style: `flex:${100 - p.split};background:var(--motor)` })),
      el("div", { class: "keys" }, key("var(--you)", `Pedaling ${p.split}%`), key("var(--motor)", `Motor ${100 - p.split}%`)));
  }
  return el("button", { type: "button", class: "insight", "data-key": p.key, "aria-pressed": "false", title: "Show in the charts and on the map", onclick: onClick },
    el("b", { text: p.title }), p.sub ? el("span", { class: "isub", text: p.sub }) : null, p.note ? el("span", { class: "note", text: p.note }) : null, ...body,
    p.bright && p.spans.length ? el("span", { class: "bright", text: `Bright: ${p.bright}. Click again to clear.` }) : null);
}

// ---------- trends ----------
const TREND_RANGES = [["90", "90 days"], ["year", "This year"], ["all", "All time"]];
let trendRange = store.get("avinox-trend-range", "90");
if (!TREND_RANGES.some(([k]) => k === trendRange)) trendRange = "90";
const trendPicks = {}; // the option picked in each chart

async function renderTrends() {
  const asked = trendRange;
  const t = await api(`/api/trends?range=${asked}&units=${units}`);
  if (!location.hash.startsWith("#/trends") || asked !== trendRange) return; // moved on meanwhile
  setTools(el("div", { class: "pills", role: "group", "aria-label": "Date range" }, TREND_RANGES.map(([k, label]) => el("button", {
    type: "button", "aria-pressed": String(k === trendRange), text: label,
    onclick: () => { trendRange = k; store.set("avinox-trend-range", k); render(); },
  }))));
  const min = units === "mi" ? "2 miles" : "3.2 km";
  // A chart, with a button for each thing it can show.
  const picker = (key, options, draw) => {
    const box = el("div", { class: "trendslot" });
    const show = () => {
      const s = options.find((o) => o.option === trendPicks[key]) || options[0];
      const tools = options.length > 1 ? el("div", { class: "pills", role: "group", "aria-label": "Shown" }, options.map((o) => el("button", {
        type: "button", "aria-pressed": String(o === s), text: o.option, onclick: () => { trendPicks[key] = o.option; show(); },
      }))) : null;
      box.replaceChildren(draw(s, tools));
    };
    show();
    return box;
  };
  const weeks = t.weeks ? picker("weeks", t.weeks.options, (s, tools) => trendCard({ title: "Riding per week", value: s.average, unit: s.unit, status: "Average" },
    columnChart(t.weeks.starts.map((w, i) => {
      const d = new Date(`${w}T12:00:00`);
      return { value: s.values[i], label: `Week of ${shortDate.format(d)}`, tick: shortDate.format(d) };
    }), { yLabel: `Riding per week, ${s.unit}`, fmt: (v, axis) => (axis ? num(v, v % 1 ? 1 : 0) : `${num(v, 1)} ${s.unit}`), height: 170 }), tools)) : null;
  if (!t.rides) {
    view.replaceChildren(...[el("div", { class: "card empty", text: `No rides of ${min} or more in these dates.` }), weeks].filter(Boolean));
    return;
  }
  document.getElementById("sub").textContent = `${t.rides} ${t.rides === 1 ? "ride" : "rides"}. Each dot is a ride. The line is the trend.`;
  const cards = t.charts.map((c) => picker(c.key, c.options, (s, tools) => trendCard(s, trendChart(s, t), tools)));
  if (weeks) cards.push(weeks);
  const rows = [];
  while (cards.length) rows.push(cards.splice(0, 2));
  view.replaceChildren(
    el("section", { class: "card trendsum" }, el("h3", { text: asked === "90" ? "Last 90 days" : TREND_RANGES.find(([k]) => k === asked)[1] }),
      t.summary.length ? el("dl", {}, t.summary.map((x) => el("div", {}, el("dt", { text: x.name }), el("dd", { text: x.text }))))
        : el("p", { class: "note", text: `Needs ${t.need} rides to show changes` })),
    ...rows.map((r) => el("div", { class: `trendrow n${r.length}` }, r)),
    el("p", { class: "note", text: `Rides under ${min} only count toward riding per week.` }));
}

function trendCard(s, chart, tools) {
  return el("section", { class: "card trend" }, el("header", {},
    el("div", { class: "tt" }, el("h3", { text: s.title }), s.sub ? el("p", { class: "isub", text: s.sub }) : null), tools,
    el("div", { class: "tv" }, el("div", { class: "num" }, s.value ?? "—", !s.value ? null : el("span", { class: "unit", text: s.unit })), el("p", { class: "isub", text: s.status }))),
    s.lines?.length > 1 && s.rides.length ? el("div", { class: "tkeys" }, s.lines.map((l) => el("span", {}, el("i", { style: `background:${figureColor(l.color)}` }), `${l.name}, ${s.unit}`))) : null,
  chart);
}

// One dot per ride and the trend line. Hover or arrow keys read a ride out, a click opens it.
function trendChart(s, t, height = 170) {
  const box = el("div", { class: "chart" });
  if (!s.rides.length) { box.append(el("div", { class: "empty", text: "No data in these dates." })); return box; }
  const draw = () => {
    const W = Math.max(240, box.clientWidth || 400), H = height, m = { l: 36, r: 6, t: 8, b: 24 };
    const iw = W - m.l - m.r, ih = H - m.t - m.b, { lo, hi, step } = s.axis;
    const x = (at) => m.l + 6 + (t.to > t.from ? (at - t.from) / (t.to - t.from) : 0.5) * (iw - 12);
    const y = (v) => m.t + ih - ((v - lo) / (hi - lo)) * ih;
    const g = svg("svg", { viewBox: `0 0 ${W} ${H}`, height: H, role: "img", "aria-label": `${s.title}: ${s.rides.length} rides, ${s.status}` });
    for (let v = lo; v <= hi; v += step) {
      g.append(svg("line", { class: "gridline", x1: m.l, x2: W - m.r, y1: y(v), y2: y(v) }));
      const n = svg("text", { class: "tick", x: m.l - 6, y: y(v) + 4, "text-anchor": "end" });
      n.textContent = num(v, step < 1 ? 1 : 0);
      g.append(n);
    }
    const long = t.to - t.from > 300 * 86400, days = (t.to - t.from) / 86400;
    const n = days < 3 ? 1 : Math.max(2, Math.min(5, Math.floor(iw / 90)));
    for (let i = 0; i < n; i++) {
      const at = n === 1 ? t.from : t.from + ((t.to - t.from) * i) / (n - 1);
      const d = svg("text", { class: "tick", x: x(n === 1 ? (t.from + t.to) / 2 : at), y: H - 6, "text-anchor": n === 1 ? "middle" : i === 0 ? "start" : i === n - 1 ? "end" : "middle" });
      d.textContent = long ? new Date(at * 1000).toLocaleDateString("en-US", { month: "short", year: "numeric" }) : shortDate.format(new Date(at * 1000));
      g.append(d);
    }
    for (const line of s.lines) {
      line.dots.forEach((v, i) => {
        const c = svg("circle", { class: "tdot", cx: x(s.rides[i].t), cy: y(v), r: 3.2 });
        c.style.fill = figureColor(line.color);
        g.append(c);
      });
      if (!line.line.length) continue;
      const l = svg("polyline", { class: "line", points: line.line.map((v, i) => `${x(s.rides[i].t)},${y(v)}`).join(" ") });
      l.style.stroke = figureColor(line.color);
      g.append(l);
    }
    const rings = s.lines.map(() => svg("circle", { r: 6, fill: "none", stroke: "var(--ink)", "stroke-width": 1.5, visibility: "hidden" }));
    const hit = svg("rect", { class: "hit", x: m.l, y: m.t, width: iw, height: ih, tabindex: 0, "aria-label": `${s.title}: arrow keys pick a ride, Enter opens it` });
    g.append(...rings, hit);
    let at = s.rides.length - 1;
    const show = (i) => {
      at = i;
      const p = s.rides[i], r = g.getBoundingClientRect(), k = r.width / W;
      rings.forEach((c, j) => { c.setAttribute("cx", x(p.t)); c.setAttribute("cy", y(s.lines[j].dots[i])); c.setAttribute("visibility", "visible"); });
      const top = Math.min(...s.lines.map((l) => y(l.dots[i])));
      showTip({ clientX: r.left + x(p.t) * k, clientY: r.top + (top - 6) * k }, [[p.text, when(new Date(p.t * 1000).toISOString())]]);
    };
    const near = (e) => {
      const r = g.getBoundingClientRect(), k = W / r.width, px = (e.clientX - r.left) * k, py = (e.clientY - r.top) * k;
      let best = 0, d = Infinity;
      for (const l of s.lines) l.dots.forEach((v, i) => { const q = Math.hypot(x(s.rides[i].t) - px, y(v) - py); if (q < d) { d = q; best = i; } });
      return best;
    };
    const open = (i) => { hideTip(); location.hash = `#/ride/${s.rides[i].id}`; };
    const hide = () => { for (const r of rings) r.setAttribute("visibility", "hidden"); hideTip(); };
    hit.addEventListener("pointermove", (e) => show(near(e)));
    hit.addEventListener("click", (e) => open(near(e)));
    hit.addEventListener("focus", () => show(at));
    hit.addEventListener("keydown", (e) => {
      if (e.key === "ArrowLeft") show(Math.max(0, at - 1));
      if (e.key === "ArrowRight") show(Math.min(s.rides.length - 1, at + 1));
      if (e.key === "Enter") open(at);
    });
    hit.addEventListener("pointerleave", hide);
    hit.addEventListener("blur", hide);
    hit.style.cursor = "pointer";
    box.replaceChildren(g);
  };
  requestAnimationFrame(draw);
  new ResizeObserver(() => draw()).observe(box);
  return box;
}

// ---------- what's collected ----------
async function renderData() {
  const f = await api("/api/fields");
  const sorted = [...f.fields];
  view.replaceChildren(
    el("section", {},
      el("div", { class: "section-head" }, el("h2", { text: "Channels" }),
        el("span", { class: "note", text: `Measured across ${f.rides} rides, ${f.samples.toLocaleString()} samples (about one per second)` })),
      el("div", { class: "card scroll", style: "padding:0" },
        el("table", {},
          el("thead", {}, el("tr", {},
            el("th", { text: "Channel" }), el("th", { text: "Unit" }),
            el("th", { text: "Samples with a value" }), el("th", { text: "Rides with data" }),
            el("th", { class: "wrap", text: "Notes" }))),
          el("tbody", {}, sorted.map((x) => el("tr", { style: "cursor:default" },
            el("td", { text: x.label }), el("td", { text: unitLabel(x.unit) || "—" }),
            el("td", { text: x.coverage_pct == null ? "—" : `${x.coverage_pct}%` }),
            el("td", { text: `${x.rides_with_data} of ${f.rides}` }),
            el("td", { class: "wrap", text: x.note }))))))),
    el("section", {}, el("div", { class: "card" },
      el("h3", { text: "How to read this" }),
      el("ul", {},
        el("li", { text: "Speed, cadence, power, torque, assist, gear and gradient are not stored when 0, so a low share means stopped, coasting or flat." }),
        el("li", { text: "Each ride also stores its start and end time, total climb and descent, and the drive-unit serial." }),
        el("li", { text: "Battery and odometer are a snapshot at the end of each ride. The bike's live state between rides is not in these files." }),
        el("li", { text: "Also in the files but not shown: motion-sensor axes, air pressure, total torque/power and a per-sample counter." }),
        el("li", { text: "Not in the files: drive unit and battery temperature (only live over Bluetooth), battery capacity in Wh, error codes, or anything from the Avinox cloud." })))));
}

// ---------- router ----------
const TITLES = { overview: "Overview", rides: "Rides", trends: "Trends", data: "What the bike records", suspension: "Suspension" };
let lastGood = null; // the route last drawn without an error, and when
async function render() {
  hideTip();
  const hash = location.hash || "#/";
  const isRide = hash.startsWith("#/ride/");
  const viewName = isRide ? "rides" : hash.startsWith("#/rides") ? "rides" : hash.startsWith("#/data") ? "data"
    : hash.startsWith("#/trends") ? "trends" : hash.startsWith("#/suspension") ? "suspension" : "overview";
  for (const a of document.querySelectorAll(".nav a")) {
    if (a.dataset.view === viewName) a.setAttribute("aria-current", "page");
    else a.removeAttribute("aria-current");
  }
  // Page header defaults; a view may override them.
  document.getElementById("title").textContent = TITLES[viewName];
  document.getElementById("crumb").hidden = true;
  setTools();
  document.title = isRide ? "Ride · ZevoSync" : `${TITLES[viewName]} · ZevoSync`;
  const ub = document.getElementById("units");
  ub.textContent = units === "mi" ? "mi" : "km";
  ub.setAttribute("aria-label", units === "mi" ? "Units: US" : "Units: metric");
  ub.title = units === "mi" ? "Switch to metric" : "Switch to US units";
  view.style.opacity = "0.6";
  // First paint: grey blocks in the shape of a page instead of an empty screen.
  if (!view.childElementCount) view.replaceChildren(el("div", { class: "skel", "aria-hidden": "true" }, el("i"), el("i"), el("i")));
  try {
    const { latest } = await loadAll();
    document.getElementById("sub").textContent = latest
      ? latest.last_sync ? `Last synced ${ago(latest.last_sync.at)}` : "Not synced yet"
      : "No rides yet";
    const m = hash.match(/^#\/ride\/(\d+)/);
    if (m) await renderRide(m[1]);
    else if (viewName === "rides") await renderRides();
    else if (viewName === "trends") await renderTrends();
    else if (viewName === "data") await renderData();
    else if (viewName === "suspension") await renderSuspension();
    else await renderOverview();
    lastGood = { hash, at: new Date() };
  } catch (e) {
    console.error(e);
    // Keep what is on screen when it is this page; say what failed and offer a retry.
    const kept = lastGood && lastGood.hash === hash;
    const msg = navigator.onLine === false ? "This device is offline."
      : /HTTP 404/.test(e.message) ? "Not found on the phone."
      : /HTTP 5\d\d/.test(e.message) ? "The phone returned an error."
      : "The phone did not answer.";
    const banner = el("div", { class: "errbar", role: "alert" },
      el("span", {}, msg, kept ? ` Showing what was loaded at ${timeFmt.format(lastGood.at)}.` : ""),
      el("button", { type: "button", class: "gbtn", text: "Try again", onclick: () => { loadAll(true).catch(() => {}).finally(render); } }));
    if (kept) { view.querySelector(".errbar")?.remove(); view.prepend(banner); }
    else view.replaceChildren(banner);
  } finally {
    view.style.opacity = "";
  }
}
function applyTheme() {
  document.documentElement.dataset.theme = theme;
  const tb = document.getElementById("theme");
  // The button shows the current mode's icon (moon or sun, both in index.html; CSS picks one).
  tb.setAttribute("aria-label", theme === "dark" ? "Theme: dark" : "Theme: light");
  tb.title = theme === "dark" ? "Switch to light mode" : "Switch to dark mode";
}
applyTheme();
/* Units and theme are shared with the phone app: the phone keeps them, a switch on either
   side changes both. "system" on the phone means the browser's own light or dark setting. */
function saveDisplay(body) {
  fetch("/api/settings/display", { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }).catch(() => {});
}
async function syncDisplay() {
  try {
    const r = await fetch("/api/settings/display", { headers: { Accept: "application/json" } });
    if (!r.ok) return;
    const d = await r.json();
    const t = d.theme === "system" ? (matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark") : d.theme;
    const changed = t !== theme || d.units !== units;
    theme = t; units = d.units === "km" ? "km" : "mi";
    store.set("avinox-theme", theme); store.set("avinox-units", units);
    if (changed) { applyTheme(); render(); }
  } catch (e) { /* the phone did not answer: keep this browser's choice */ }
}
syncDisplay();
document.addEventListener("visibilitychange", () => { if (!document.hidden) syncDisplay(); });
document.getElementById("theme").addEventListener("click", () => {
  theme = theme === "dark" ? "light" : "dark";
  store.set("avinox-theme", theme);
  saveDisplay({ theme });
  applyTheme();
  render(); // charts read the color tokens when they draw
});
document.getElementById("units").addEventListener("click", () => {
  units = units === "km" ? "mi" : "km";
  store.set("avinox-units", units);
  saveDisplay({ units });
  render();
});
// Footer: the app version serving the page.
async function renderFooter() {
  const foot = document.getElementById("foot");
  try {
    const s = await api("/api/server");
    foot.textContent = `Served by the phone app ${s.version}`;
    document.getElementById("foot2").textContent = foot.textContent;
  } catch { foot.textContent = ""; }
}
renderFooter();
addEventListener("hashchange", render);
document.addEventListener("click", (e) => {
  const a = e.target.closest(".nav a, a.brand");
  if (a) {
    const targetHash = a.getAttribute("href");
    if (location.hash === targetHash || (targetHash === "#/" && (!location.hash || location.hash === "#/"))) {
      render();
    }
  }
});
// New uploads arrive in the background; refresh the data every 5 minutes. Only the read-only
// views are redrawn: a ride page and Suspension hold work in progress (an open dialog,
// typed text, a capture), and redrawing them would throw it away. Nothing is redrawn while a
// dialog is open or a field has focus, and a failed refresh keeps the page as it is.
setInterval(async () => {
  try { await loadAll(true, true); } catch { return; }
  const h = location.hash || "#/";
  const holdsWork = /^#\/(ride\/|suspension)/.test(h);
  const busy = document.querySelector(".susp-overlay, [role=dialog]")
    || ["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement?.tagName);
  if (!holdsWork && !busy) render();
}, 300000);
render();
