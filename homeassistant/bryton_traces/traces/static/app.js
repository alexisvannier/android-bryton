"use strict";

const $ = (id) => document.getElementById(id);
const SVG = "http://www.w3.org/2000/svg";
const number = (v, digits = 0) => v.toLocaleString("fr-FR", { minimumFractionDigits: digits, maximumFractionDigits: digits });
const km = (m) => `${number(m / 1000, 1)} km`;
const kmh = (v) => (v == null ? "–" : `${number(v, 1)} km/h`);
const metres = (v) => (v == null ? "–" : `${number(v)} m`);
const date = (t, options) => new Date(t * 1000).toLocaleString("fr-FR", options);
const time = (t) => date(t, { hour: "2-digit", minute: "2-digit" });
const day = (t) => date(t, { weekday: "short", day: "numeric", month: "short", year: "numeric" });

function duration(s) {
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60);
  if (h) return `${h} h ${String(m).padStart(2, "0")}`;
  return m ? `${m} min` : `${Math.round(s)} s`;
}

function el(tag, props = {}, ...children) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children);
  return node;
}

function svg(tag, attributes, parent) {
  const node = document.createElementNS(SVG, tag);
  for (const [k, v] of Object.entries(attributes)) node.setAttribute(k, v);
  parent?.append(node);
  return node;
}

async function api(path, options) {
  const response = await fetch(path, options);
  const body = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(body.error || `erreur ${response.status}`);
  return body;
}

function say(message) {
  $("status").textContent = message;
  $("status").hidden = !message;
}

// ---------- List ----------

let opened = null; // { id, close }
let rides = [];
let year = null, month = null; // shown period; month is 0 to 11

const yearOf = (r) => new Date(r.start * 1000).getFullYear();
const monthOf = (r) => new Date(r.start * 1000).getMonth();
const sum = (items) => items.reduce((total, r) => total + r.distance, 0);
const count = (n) => `${n} sortie${n > 1 ? "s" : ""}`;
const wholeKm = (m) => `${number(m / 1000)} km`;
const monthName = (m) => new Date(2000, m, 1).toLocaleString("fr-FR", { month: "long" });
const distinct = (values) => [...new Set(values)].sort((a, b) => a - b);

async function refresh() {
  try {
    rides = await api("api/rides"); // most recent first
  } catch (e) {
    return say(`Impossible de lire la liste : ${e.message}`);
  }
  render();
}

/** Shows the chosen year and month, or the most recent ones if they no longer have rides. */
function render() {
  opened?.close();
  $("total").textContent = rides.length ? `${count(rides.length)} · ${km(sum(rides))} parcourus` : "";
  $("periods").hidden = !rides.length;
  if (!rides.length) {
    $("list").replaceChildren(el("p", { className: "muted" }, "Aucune sortie pour l'instant. Ajoute les fichiers .fit du dossier Téléchargements/BrytonFit de ton téléphone."));
    return;
  }
  const years = distinct(rides.map(yearOf));
  if (!years.includes(year)) {
    year = years.at(-1);
    month = null;
  }
  const inYear = rides.filter((r) => yearOf(r) === year);
  const months = distinct(inYear.map(monthOf));
  if (!months.includes(month)) month = months.at(-1);

  tabs($("years"), years, year, (y) => [el("strong", {}, String(y)), ...(y === year ? [el("span", {}, `(${wholeKm(sum(inYear))})`)] : [])],
    (y) => { year = y; month = null; });
  tabs($("months"), months, month, (m) => {
    const items = inYear.filter((r) => monthOf(r) === m);
    return [el("strong", {}, `${monthName(m)} (${items.length})`), el("span", {}, wholeKm(sum(items)))];
  }, (m) => { month = m; });
  $("list").replaceChildren(...inYear.filter((r) => monthOf(r) === month).map(rideNode));
}

function tabs(nav, values, active, label, choose) {
  nav.replaceChildren(...values.map((v) => {
    const button = el("button", { type: "button", className: "tab" }, ...label(v));
    if (v === active) button.setAttribute("aria-current", "true");
    button.onclick = () => {
      choose(v);
      render();
      nav.querySelector("[aria-current]").focus();
    };
    return button;
  }));
  // Keep the active tab visible when the row scrolls, without moving the page.
  const current = nav.querySelector("[aria-current]");
  nav.scrollLeft = current.offsetLeft - (nav.clientWidth - current.offsetWidth) / 2;
}

function rideNode(ride) {
  const panel = el("div", { className: "detail", hidden: true, id: `ride-${ride.id}` });
  const open = el("button", { className: "open", type: "button" },
    el("span", {}, el("span", { className: "day" }, day(ride.start)), el("span", { className: "muted" }, time(ride.start))),
    el("span", { className: "num" }, km(ride.distance)),
    el("span", { className: "num extra" }, duration(ride.moving)),
    el("span", { className: "num extra" }, kmh(ride.avg_speed)));
  open.setAttribute("aria-expanded", "false");
  open.setAttribute("aria-controls", panel.id);
  open.onclick = () => (opened?.id === ride.id ? opened.close() : expand(ride, open, panel));

  const trash = el("button", { className: "trash", type: "button", title: "Supprimer" });
  trash.setAttribute("aria-label", `Supprimer la sortie du ${day(ride.start)} à ${time(ride.start)}`);
  svg("path", { d: "M9 3v1H4v2h16V4h-5V3H9zM6 8v12a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2V8H6zm3 2h2v9H9v-9zm4 0h2v9h-2v-9z" }, svg("svg", { viewBox: "0 0 24 24", "aria-hidden": "true" }, trash));
  trash.onclick = () => askDelete(ride);
  return el("article", { className: "ride" }, el("div", { className: "row" }, open, trash), panel);
}

function askDelete(ride) {
  const dialog = $("confirm");
  $("confirm-text").textContent = `${day(ride.start)} à ${time(ride.start)}, ${km(ride.distance)}`;
  dialog.returnValue = "no";
  dialog.onclose = async () => {
    if (dialog.returnValue !== "yes") return;
    try {
      await api(`api/rides/${ride.id}`, { method: "DELETE" });
      say("Sortie supprimée.");
    } catch (e) {
      say(`Suppression impossible : ${e.message}`);
    }
    refresh();
  };
  dialog.showModal();
}

// ---------- Ride ----------

async function expand(ride, button, panel) {
  opened?.close();
  let map = null;
  const current = opened = {
    id: ride.id,
    close() {
      map?.remove();
      panel.replaceChildren();
      panel.hidden = true;
      button.setAttribute("aria-expanded", "false");
      opened = null;
    },
  };
  button.setAttribute("aria-expanded", "true");
  panel.hidden = false;
  panel.replaceChildren(el("p", { className: "muted" }, "Chargement…"));
  let detail;
  try {
    detail = await api(`api/rides/${ride.id}`);
  } catch (e) {
    if (opened === current) panel.replaceChildren(el("p", {}, `Impossible d'ouvrir cette sortie : ${e.message}`));
    return;
  }
  if (opened !== current) return;

  const points = detail.points.filter((p) => p.d != null);
  const located = points.filter((p) => p.lat != null);
  panel.replaceChildren(stats(detail));

  // The map and the curves share one cursor.
  const listeners = [];
  const select = (i) => listeners.forEach((f) => f(points[i], i));
  if (located.length > 1) {
    const box = el("div", { className: "map" });
    panel.append(box);
    map = drawMap(box, points, located, select, listeners);
  } else {
    panel.append(el("p", { className: "muted" }, "Pas de position GPS dans cette sortie : aucun tracé à afficher."));
  }
  if (points.length > 1 && points.at(-1).d > 0) {
    chart(panel, points, { key: "v", title: "Vitesse", unit: "km/h", digits: 1, color: "var(--speed)", zero: true }, select, listeners);
    if (points.some((p) => p.h != null)) {
      chart(panel, points, { key: "h", title: "Altitude", unit: "m", digits: 0, color: "var(--relief)", minSpan: 20 }, select, listeners);
      panel.append(el("p", { className: "muted" }, "Altitude et dénivelé estimés d'après le relief du terrain : le Rider One ne les mesure pas. Ponts et tunnels peuvent fausser le résultat."));
    } else if (located.length) {
      panel.append(el("p", { className: "muted" }, "Relief indisponible pour l'instant : le dénivelé n'a pas pu être calculé."));
    }
    panel.append(table(points));
  }
}

function stats(d) {
  const heights = d.points.map((p) => p.h).filter((h) => h != null);
  const items = [
    ["Date", date(d.start, { day: "numeric", month: "long", year: "numeric" })],
    ["Départ", time(d.start)],
    ["Arrivée", time(d.start + d.elapsed)],
    ["Distance", `${number(d.distance / 1000, 2)} km`],
    ["Durée totale", duration(d.elapsed)],
    ["En mouvement", duration(d.moving)],
    ["Vitesse moyenne", kmh(d.avg_speed)],
    ["Vitesse max", kmh(d.max_speed)],
  ];
  if (d.ascent != null) {
    items.push(["Dénivelé +", metres(d.ascent)], ["Dénivelé −", metres(d.descent)]);
    items.push(["Altitude min / max", `${number(Math.min(...heights))} / ${number(Math.max(...heights))} m`]);
  }
  if (d.calories) items.push(["Calories", `${number(d.calories)} kcal`]);
  return el("dl", { className: "stats" }, ...items.map(([k, v]) => el("div", {}, el("dt", {}, k), el("dd", {}, v))));
}

function drawMap(box, points, located, select, listeners) {
  const css = getComputedStyle(document.documentElement);
  const color = css.getPropertyValue("--speed").trim();
  const map = L.map(box, { scrollWheelZoom: false });
  L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
    maxZoom: 19,
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap contributors</a>',
    // Home Assistant hides the referrer, which OpenStreetMap requires.
    referrerPolicy: "strict-origin-when-cross-origin",
  }).addTo(map);
  // Break the line where the GPS signal was lost.
  const parts = [[]];
  for (const p of points) {
    if (p.lat != null) parts.at(-1).push([p.lat, p.lon]);
    else if (parts.at(-1).length) parts.push([]);
  }
  L.polyline(parts, { color: "#ffffff", weight: 8, opacity: 0.9, interactive: false }).addTo(map);
  const line = L.polyline(parts, { color, weight: 4 }).addTo(map);
  const end = (p, fill, label) => L.circleMarker([p.lat, p.lon], { radius: 7, color: "#ffffff", weight: 2, fillColor: fill, fillOpacity: 1 }).bindTooltip(label).addTo(map);
  end(located.at(-1), "#191919", "Arrivée");
  end(located[0], "#008a17", "Départ");
  map.fitBounds(line.getBounds(), { padding: [20, 20], maxZoom: 17 });

  const cursor = L.circleMarker([0, 0], { radius: 8, color: "#ffffff", weight: 3, fillColor: color, fillOpacity: 1, interactive: false });
  listeners.push((p) => (p && p.lat != null ? cursor.setLatLng([p.lat, p.lon]).addTo(map) : cursor.remove()));
  const nearest = (e) => {
    let best = -1, min = Infinity;
    const scale = Math.cos((e.latlng.lat * Math.PI) / 180);
    points.forEach((p, i) => {
      if (p.lat == null) return;
      const distance = (p.lat - e.latlng.lat) ** 2 + ((p.lon - e.latlng.lng) * scale) ** 2;
      if (distance < min) [best, min] = [i, distance];
    });
    select(best);
  };
  line.on("click mousemove", nearest);
  return map;
}

function ticks(min, max, count) {
  const rough = (max - min) / count || 1;
  const power = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 5, 10].map((m) => m * power).find((s) => s >= rough);
  const values = [];
  for (let v = Math.ceil(min / step) * step; v <= max + step / 1e6; v += step) values.push(v);
  return values;
}

function chart(panel, points, o, select, listeners) {
  const readout = el("span", { className: "readout" });
  const root = svg("svg", { class: "chart", tabindex: 0, role: "img", "aria-label": `${o.title} selon la distance. Flèches gauche et droite pour parcourir.` });
  panel.append(el("figure", { className: "figure" }, el("figcaption", {}, `${o.title} (${o.unit})`, readout), root));
  const left = 38, right = 12, top = 10, bottom = 24, height = 170;
  const values = points.map((p) => p[o.key]);
  const known = values.filter((v) => v != null);
  let min = o.zero ? 0 : Math.min(...known), max = Math.max(...known, o.zero ? 10 : -Infinity);
  if (o.minSpan && max - min < o.minSpan) { // do not turn flat ground into mountains
    const middle = (min + max) / 2;
    min = middle - o.minSpan / 2;
    max = middle + o.minSpan / 2;
  }
  max += (max - min) * 0.05;
  const length = points.at(-1).d;
  let width = 0, x, y, line, dot, index = -1;

  function draw() {
    width = root.clientWidth;
    if (!width) return;
    root.replaceChildren();
    root.setAttribute("viewBox", `0 0 ${width} ${height}`);
    x = (d) => left + (d / length) * (width - left - right);
    y = (v) => height - bottom - ((v - min) / (max - min)) * (height - top - bottom);
    for (const v of ticks(min, max, 4)) {
      svg("line", { class: "grid", x1: left, x2: width - right, y1: y(v), y2: y(v) }, root);
      svg("text", { x: left - 6, y: y(v) + 4, "text-anchor": "end" }, root).textContent = number(v);
    }
    for (const v of ticks(0, length / 1000, Math.min(8, width / 80))) {
      const anchor = x(v * 1000) > width - 30 ? "end" : "middle";
      svg("text", { x: x(v * 1000), y: height - 6, "text-anchor": anchor }, root).textContent = v === 0 ? "0 km" : number(v, v % 1 ? 1 : 0);
    }
    const runs = [];
    let run = null;
    points.forEach((p, i) => {
      if (values[i] == null) return void (run = null);
      if (!run) runs.push(run = []);
      run.push(`${x(p.d).toFixed(1)},${y(values[i]).toFixed(1)}`);
    });
    for (const r of runs) {
      const base = height - bottom;
      svg("path", { class: "area", fill: o.color, d: `M${r[0].split(",")[0]},${base}L${r.join("L")}L${r.at(-1).split(",")[0]},${base}Z` }, root);
      svg("path", { class: "curve", stroke: o.color, d: `M${r.join("L")}` }, root);
    }
    line = svg("line", { class: "cursor", y1: top, y2: height - bottom, visibility: "hidden" }, root);
    dot = svg("circle", { class: "dot", r: 5, fill: o.color, visibility: "hidden" }, root);
    if (index >= 0) show(points[index], index);
  }

  function show(p, i) {
    index = p ? i : -1;
    const value = p ? values[i] : null;
    readout.textContent = p ? `${value == null ? "–" : number(value, o.digits)} ${o.unit} · ${number(p.d / 1000, 2)} km · ${time(p.t)}` : "";
    if (!line) return;
    line.setAttribute("visibility", p ? "visible" : "hidden");
    dot.setAttribute("visibility", value == null ? "hidden" : "visible");
    if (!p) return;
    line.setAttribute("x1", x(p.d));
    line.setAttribute("x2", x(p.d));
    if (value != null) {
      dot.setAttribute("cx", x(p.d));
      dot.setAttribute("cy", y(value));
    }
  }

  function follow(e) {
    const d = ((e.clientX - root.getBoundingClientRect().left - left) / (width - left - right)) * length;
    let low = 0, high = points.length - 1;
    while (high - low > 1) {
      const middle = (low + high) >> 1;
      if (points[middle].d < d) low = middle; else high = middle;
    }
    select(d - points[low].d < points[high].d - d ? low : high);
  }
  root.onpointermove = follow;
  root.onpointerdown = follow;
  root.onpointerleave = (e) => e.pointerType === "mouse" && select(-1);
  root.onkeydown = (e) => {
    const step = { ArrowLeft: -1, ArrowRight: 1, PageDown: -20, PageUp: 20 }[e.key];
    if (!step) return;
    e.preventDefault();
    select(Math.max(0, Math.min(points.length - 1, index + step)));
  };
  listeners.push(show);
  new ResizeObserver(() => root.clientWidth !== width && draw()).observe(root);
  draw();
}

function table(points) {
  const rows = [];
  let first = points[0];
  for (let i = 1; i < points.length; i++) {
    const p = points[i], last = i === points.length - 1;
    if (Math.floor(p.d / 1000) === Math.floor(first.d / 1000) && !last) continue;
    const metresRidden = p.d - first.d, seconds = p.t - first.t;
    if (metresRidden > 0 && seconds > 0) {
      rows.push([`${number(p.d / 1000, 1)}`, time(p.t), duration(seconds), number((metresRidden / seconds) * 3.6, 1), p.h == null ? "–" : number(p.h)]);
    }
    first = p;
  }
  const line = (cells, tag) => el("tr", {}, ...cells.map((c) => el(tag, {}, c)));
  return el("details", {}, el("summary", {}, "Tableau par kilomètre"),
    el("div", { className: "scroll" }, el("table", {},
      el("thead", {}, line(["km", "Heure", "Temps", "km/h (arrêts compris)", "Altitude (m)"], "th")),
      el("tbody", {}, ...rows.map((r) => line(r, "td"))))));
}

// ---------- Import ----------

$("add").onclick = () => $("files").click();
$("files").onchange = async (e) => {
  const files = [...e.target.files];
  e.target.value = "";
  $("add").disabled = true;
  let added = 0, known = 0;
  const errors = [];
  for (const [i, file] of files.entries()) {
    say(`Import ${i + 1} / ${files.length}…`);
    try {
      const result = await api("api/rides", { method: "POST", headers: { "Content-Type": "application/octet-stream" }, body: file });
      result.added ? added++ : known++;
    } catch (error) {
      errors.push(`${file.name} : ${error.message}`);
    }
  }
  $("add").disabled = false;
  await refresh();
  say([`${added} ajoutée(s), ${known} déjà présente(s)${errors.length ? `, ${errors.length} en échec` : ""}.`, ...errors].join("\n"));
};

refresh();
