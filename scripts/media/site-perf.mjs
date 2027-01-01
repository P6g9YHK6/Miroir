// The website's numbers: the performance page's tiles, curves and before and after, and the
// comparison with other ways of showing a phone's screen, on both pages.
//
// history: the lines of perf-history's history.jsonl, oldest first (CI's measurements of each main
// run). compare: site/compare.json. Returns the HTML that fills the pages' {{...}} placeholders.
// Charts are inline SVG made here; site/charts.js only adds the hover readout. Every chart has a
// table with the same numbers.

const esc = s => String(s).replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]));
// Categorical slots, validated in this order on a white surface (dataviz reference palette)
const SERIES = ['#257de0', '#f47230', '#00b894', '#f2a600'];
const fmt = (v, unit) => v == null ? 'none' : (Math.abs(v) >= 100 ? Math.round(v).toLocaleString('en-US') : +v.toFixed(v < 1 ? 2 : 1)) + (unit ? ' ' + unit : '');

// The curves: one unit each, at most four series, so one axis and a legend that stays readable
const CHARTS = [
  {id: 'size', title: 'App size', unit: 'KB', better: 'lower', note: 'What a phone downloads. Most phones get the arm64 APK.',
    series: [['static.size.full_kb', 'Universal APK'], ['static.size.full_arm64_kb', 'For arm64 phones'], ['static.size.light_kb', 'Miroir Light']]},
  {id: 'latency', title: 'Delay, screen to page', unit: 'ms', better: 'lower', note: 'From the phone’s screen changing to the change drawn in a browser’s page.',
    series: [['full.latency.page_mjpeg_ms', 'MJPEG'], ['full.latency.page_h264_ms', 'H.264 over HTTPS'], ['full.latency.page_h264_http_ms', 'H.264 over HTTP']]},
  {id: 'alloc', title: 'Memory churn while streaming', unit: 'MB/s', better: 'lower', note: 'Memory the app takes and throws away each second; the garbage collector has to clean it up.',
    series: [['full.mjpeg1.alloc_mb_s', 'One viewer, MJPEG'], ['full.mjpeg2.alloc_mb_s', 'Two viewers, MJPEG'], ['full.h264_1.alloc_mb_s', 'One viewer, H.264'], ['full.browser.alloc_mb_s', 'The viewer page']]},
  {id: 'gc', title: 'Garbage collections', unit: 'a minute', better: 'lower', note: 'Each one is work for the phone’s processor, and a possible stutter.',
    series: [['full.mjpeg1.gc_min', 'One viewer, MJPEG'], ['full.mjpeg2.gc_min', 'Two viewers, MJPEG'], ['full.browser.gc_min', 'The viewer page']]},
  {id: 'cpu', title: 'Processor while streaming', unit: '%', better: 'lower', note: 'The app’s share of one processor core, on a moving screen.',
    series: [['full.mjpeg1.cpu_pct', 'One viewer, MJPEG'], ['full.mjpeg2.cpu_pct', 'Two viewers, MJPEG'], ['full.h264_1.cpu_pct', 'One viewer, H.264'], ['full.browser.cpu_pct', 'The viewer page'], ['full.sound.cpu_pct', 'Sound only']]},
  {id: 'idle', title: 'Processor when nobody watches', unit: '%', better: 'lower', note: 'Streaming on, nobody connected, or paused: ideally nothing runs. Motion detection looks a few times a second.',
    series: [['full.idle.cpu_pct', 'Nobody watching'], ['full.h264_idle.cpu_pct', 'Nobody watching, H.264'], ['full.paused.cpu_pct', 'Paused'], ['full.motion.cpu_pct', 'Motion detection']]},
  {id: 'fps', title: 'Frames a viewer gets', unit: 'fps', better: 'higher', note: 'Set to 30 frames a second, on a moving screen.',
    // Until 2027-01-01 the probe counted MJPEG frames only, so H.264 read 0: those aren't numbers
    series: [['full.mjpeg1.viewer_fps', 'One viewer, MJPEG'], ['full.mjpeg2.viewer_fps', 'Each of two viewers'], ['full.h264_1.viewer_fps', 'One viewer, H.264'], ['full.slow_viewer.viewer_fps', 'Beside a slow viewer']], noZero: ['full.h264_1.viewer_fps']},
  {id: 'pss', title: 'Memory in use', unit: 'MB', better: 'lower', note: 'The app’s own memory (PSS) while streaming.',
    series: [['full.mjpeg1.pss_mb', 'One viewer, MJPEG'], ['full.idle.pss_mb', 'Nobody watching'], ['light.mjpeg1.pss_mb', 'Miroir Light, one viewer']]},
  {id: 'start', title: 'Cold start', unit: 'ms', better: 'lower', note: 'From tapping the icon to the first frame, the app not running before.',
    series: [['full.start.cold_ms', 'Miroir'], ['light.start.cold_ms', 'Miroir Light']]},
  {id: 'conn', title: 'Connections from an open page', unit: 'a minute', better: 'lower', shift: false,
    note: 'New connections a browser on the viewer page opens to the phone. The first runs also counted the page loading, so they read high.',
    series: [['full.browser.accepted_min', 'The viewer page']]},
];

const TILES = [
  ['static.size.full_arm64_kb', 'APK for most phones', 'KB'],
  ['static.size.light_kb', 'Miroir Light', 'KB'],
  ['full.latency.page_mjpeg_ms', 'Delay to the page, MJPEG', 'ms'],
  ['full.latency.page_h264_ms', 'Delay to the page, H.264', 'ms'],
  ['full.mjpeg1.alloc_mb_s', 'Memory churn, one viewer', 'MB/s'],
  ['full.mjpeg1.cpu_pct', 'Processor, one viewer', '%'],
  ['full.idle.cpu_pct', 'Processor, nobody watching', '%'],
  ['full.start.cold_ms', 'Cold start', 'ms'],
];

const shortCommit = c => c.slice(0, 7);
// Measured afterwards by scripts/perf/backfill.py, not by CI at the time: a release's own line
// (later: true), or a CI run's numbers it lacked (later: [keys])
const later = (r, key) => r.later === true || (Array.isArray(r.later) && r.later.includes(key));
const runName = r => `${r.version} · ${shortCommit(r.commit)} · ${day(r.date)}`;
const day = d => d.slice(0, 10);

// The first CI run after the ones measured later: there the machine changes, so the curves break
const ciFrom = runs => runs.findIndex((r, i) => i && !r.later && runs[i - 1].later);

function lineChart(c, runs) {
  const W = 640, H = 240, L = 52, R = 16, T = 16, B = 30;
  const series = c.series.map(([key, name], i) => ({key, name, color: SERIES[i],
    points: runs.map((r, x) => [x, r.values[key], later(r, key)]).filter(p => p[1] != null && !(p[1] === 0 && c.noZero?.includes(key)))}))
    .filter(s => s.points.length);
  if (!series.length) return '';
  const all = series.flatMap(s => s.points.map(p => p[1]));
  const top = niceMax(Math.max(...all));
  const xs = i => L + (runs.length < 2 ? (W - L - R) / 2 : i * (W - L - R) / (runs.length - 1));
  const ys = v => T + (H - T - B) * (1 - v / top);
  const ticks = [0, top / 2, top];
  let svg = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-labelledby="${c.id}-t" class="plot">`;
  for (const t of ticks) svg += `<line x1="${L}" x2="${W - R}" y1="${ys(t)}" y2="${ys(t)}" class="grid"/><text x="${L - 8}" y="${ys(t) + 4}" class="tick" text-anchor="end">${fmt(t)}</text>`;
  // Releases: where the version changes
  runs.forEach((r, i) => {
    if (i && r.version !== runs[i - 1].version) svg += `<line x1="${xs(i)}" x2="${xs(i)}" y1="${T}" y2="${H - B}" class="release"/><text x="${xs(i) + 4}" y="${T + 10}" class="tick">${esc(r.version)}</text>`;
  });
  const cut = ciFrom(runs);
  if (cut > 0) svg += `<line x1="${xs(cut)}" x2="${xs(cut)}" y1="${T}" y2="${H - B}" class="machine"/><text x="${xs(cut) - 4}" y="${H - B - 6}" class="tick" text-anchor="end">measured later</text><text x="${xs(cut) + 4}" y="${H - B - 6}" class="tick">CI</text>`;
  svg += `<text x="${L}" y="${H - 8}" class="tick">${esc(day(runs[0].date))}</text><text x="${W - R}" y="${H - 8}" class="tick" text-anchor="end">${esc(day(runs[runs.length - 1].date))}</text>`;
  for (const s of series) {
    // Two machines never join in one line: a new stroke where the points stop being "measured later"
    const d = s.points.map((p, i) => (i && p[2] === s.points[i - 1][2] ? 'L' : 'M') + xs(p[0]).toFixed(1) + ' ' + ys(p[1]).toFixed(1)).join('');
    svg += `<path d="${d}" fill="none" stroke="${s.color}" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>`;
    const [lx, lv] = s.points[s.points.length - 1];
    svg += `<circle cx="${xs(lx)}" cy="${ys(lv)}" r="4" fill="${s.color}" stroke="#fff" stroke-width="2"/>`;
  }
  svg += `<line class="cross" x1="0" x2="0" y1="${T}" y2="${H - B}" visibility="hidden"/></svg>`;
  const data = {x: runs.map(r => runName(r) + (series.some(s => r.values[s.key] != null && later(r, s.key)) ? ' · measured later' : '')),
    left: L, right: R, width: W, unit: c.unit, series: series.map(s => ({name: s.name, color: s.color, v: runs.map(r => r.values[s.key] ?? null)}))};
  const legend = series.length > 1 ? `<ul class="legend">${series.map(s => `<li><i style="background:${s.color}"></i>${esc(s.name)}</li>`).join('')}</ul>` : '';
  const last = runs[runs.length - 1].values;
  const table = `<details class="data"><summary>The numbers</summary><div class="scroll"><table><thead><tr><th scope="col">Run</th>${series.map(s => `<th scope="col">${esc(s.name)}</th>`).join('')}</tr></thead><tbody>${
    runs.map(r => `<tr><th scope="row">${esc(r.version)} <code>${shortCommit(r.commit)}</code> ${esc(day(r.date))}</th>${series.map(s => `<td>${fmt(r.values[s.key], '')}${r.values[s.key] != null && later(r, s.key) ? '<sup title="Measured later">L</sup>' : ''}</td>`).join('')}</tr>`).join('')}</tbody></table></div></details>`;
  return `<figure class="chart" id="${c.id}"><figcaption><h3 id="${c.id}-t">${esc(c.title)} <span>${esc(c.unit)}, ${c.better} is better</span></h3>
<p>${esc(c.note)} Now: ${series.map(s => `${esc(s.name)} ${fmt(last[s.key], c.unit)}`).join('; ')}.</p></figcaption>
${legend}<div class="frame" tabindex="0" data-chart='${esc(JSON.stringify(data))}'>${svg}<div class="tip" hidden></div></div>${table}</figure>`;
}

function niceMax(v) {
  if (!(v > 0)) return 1;
  const p = 10 ** Math.floor(Math.log10(v)), m = v / p;
  return (m <= 1 ? 1 : m <= 2 ? 2 : m <= 2.5 ? 2.5 : m <= 5 ? 5 : 10) * p;
}

// Before and after: the first run that measured a value against the newest, as a change in percent,
// on the newest run's machine only (a CI number against one measured later compares two machines)
function beforeAfter(runs, targets) {
  const rows = [];
  for (const c of CHARTS.filter(c => c.shift !== false)) for (const [key, name] of c.series) {
    const newest = runs.filter(r => r.values[key] != null).at(-1);
    const had = newest ? runs.filter(r => r.values[key] != null && later(r, key) === later(newest, key)) : [];
    if (had.length < 2) continue;
    const a = had[0].values[key], b = had[had.length - 1].values[key];
    if (!a) continue;
    const change = (b - a) / a * 100, good = c.better === 'lower' ? change < 0 : change > 0;
    rows.push({label: `${c.title}: ${name}`, a, b, unit: c.unit, change, good, from: had[0]});
  }
  if (!rows.length) return '';
  const max = Math.max(...rows.map(r => Math.min(100, Math.abs(r.change))), 1);
  const bars = rows.map(r => {
    const w = Math.min(100, Math.abs(r.change)) / max * 100;
    const tag = Math.abs(r.change) < 0.5 ? 'same' : `${r.change > 0 ? '+' : '−'}${Math.abs(r.change) >= 10 ? Math.round(Math.abs(r.change)) : Math.abs(r.change).toFixed(1)}%`;
    return `<li><span class="what">${esc(r.label)}</span><span class="meter"><i class="${r.good ? 'good' : Math.abs(r.change) < 0.5 ? '' : 'bad'}" style="width:${w.toFixed(1)}%"></i></span><span class="num">${tag}</span><span class="was">${fmt(r.a, r.unit)} → ${fmt(r.b, r.unit)}</span></li>`;
  }).join('');
  return `<ul class="shift">${bars}</ul>`;
}

const cite = (ids, compare, order, at = '#src-') => (ids || []).map(id => {
  if (!order.includes(id)) order.push(id);
  const n = order.indexOf(id) + 1;
  return `<a href="${at}${id}" aria-label="Source ${n}: ${esc(compare.sources[id].title)}">${n}</a>`;
}).join(',').replace(/^(.+)$/, '<sup>$1</sup>');

// Miroir's delay as measured, for the comparison: H.264 over HTTPS, MJPEG, H.264 over HTTP
function miroirLatency(latest) {
  const v = k => latest?.values[k];
  const got = [['full.latency.page_h264_ms', 'H.264, HTTPS'], ['full.latency.page_mjpeg_ms', 'MJPEG'], ['full.latency.page_h264_http_ms', 'H.264, HTTP']]
    .filter(([k]) => v(k) != null).map(([k, l]) => ({ms: v(k), label: l}));
  return got;
}

function compareTable(compare, latest, {short, order, at}) {
  const shown = compare.solutions.filter(s => s.published);
  const rows = compare.rows.filter(r => !short || r.short);
  const mine = miroirLatency(latest);
  const cell = (s, r) => {
    const v = s.values[r.id];
    if (v?.measured) return mine.length ? `${mine.map(m => `${Math.round(m.ms)} ms (${esc(m.label)})`).join('; ')}<sup><a href="performance.html#how" aria-label="How it is measured">*</a></sup>` : '<span class="none">Not measured yet</span>';
    if (!v) return '<span class="none">No source</span>';
    return esc(v.text) + cite(v.source, compare, order, at);
  };
  return `<div class="scroll"><table class="vs"><thead><tr><td></td>${shown.map(s => `<th scope="col"${s.id === 'miroir' ? ' class="us"' : ''}>${esc(s.name)}</th>`).join('')}</tr></thead><tbody>${
    rows.map(r => `<tr><th scope="row">${esc(r.label)}</th>${shown.map(s => `<td${s.id === 'miroir' ? ' class="us"' : ''}>${cell(s, r)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;
}

// Delay as bars: Miroir's, measured, next to every published figure of the others
function latencyBars(compare, latest, order) {
  const rows = miroirLatency(latest).map(m => ({who: 'Miroir', what: m.label + ', measured by CI', ms: m.ms, us: true}));
  for (const s of compare.solutions.filter(s => s.published && s.id !== 'miroir')) {
    const v = s.values.latency;
    if (!v?.ms) continue;
    v.ms.forEach((ms, i) => rows.push({who: s.name, what: v.labels[i], ms, src: v.source}));
  }
  if (!rows.length) return '';
  rows.sort((a, b) => a.ms - b.ms);
  const max = niceMax(Math.max(...rows.map(r => r.ms)));
  return `<ul class="delays">${rows.map(r => `<li${r.us ? ' class="us"' : ''}><span class="what"><b>${esc(r.who)}</b> ${esc(r.what)}${r.src ? cite(r.src, compare, order) : ''}</span><span class="meter"><i style="width:${(r.ms / max * 100).toFixed(1)}%"></i></span><span class="num">${Math.round(r.ms)} ms</span></li>`).join('')}</ul>`;
}

function sourceList(compare, order) {
  return `<ol class="sources">${order.map(id => {
    const s = compare.sources[id];
    return `<li id="src-${id}"><a href="${esc(s.url)}">${esc(s.title)}</a>, ${esc(s.by)}.${s.note ? ' ' + esc(s.note) + '.' : ''} Read ${esc(compare.accessed)}.</li>`;
  }).join('')}</ol>`;
}

export function build(history, compare) {
  // Runs with a device measurement; one that only got the static numbers has too little to draw
  const runs = history.filter(r => Object.keys(r.values).some(k => k.startsWith('full.')));
  const latest = runs[runs.length - 1];
  const order = [];
  const out = {};
  out.COMPARE_SHORT = compareTable(compare, latest, {short: true, order, at: '#see-'});
  out.COMPARE_SHORT_SOURCES = order.map((id, i) => `<li id="see-${id}"><a href="${esc(compare.sources[id].url)}">${esc(compare.sources[id].title)}</a>, ${esc(compare.sources[id].by)}</li>`).join('');
  const order2 = [];
  out.COMPARE_DELAYS = latencyBars(compare, latest, order2);
  out.COMPARE_FULL = compareTable(compare, latest, {short: false, order: order2});
  out.COMPARE_SOURCES = sourceList(compare, order2);
  if (!latest) {
    Object.assign(out, {PERF_TILES: '<p>No measurements yet.</p>', PERF_CHARTS: '', PERF_SHIFT: '', PERF_RUNS: '0', PERF_LATER: '', PERF_LATEST: 'none', PERF_FIRST: 'none'});
    return out;
  }
  out.PERF_TILES = `<dl class="stats">${TILES.filter(([k]) => latest.values[k] != null)
    .map(([k, label, unit]) => `<div><dt>${esc(label)}</dt><dd>${fmt(latest.values[k])}<small> ${esc(unit)}</small></dd></div>`).join('')}</dl>`;
  out.PERF_CHARTS = CHARTS.map(c => lineChart(c, runs)).join('\n');
  out.PERF_SHIFT = beforeAfter(runs);
  out.PERF_RUNS = String(runs.length);
  // Said where the numbers come from: what was measured afterwards, and since when
  const old = runs.filter(r => r.later === true), patched = runs.filter(r => Array.isArray(r.later) && r.later.length);
  out.PERF_LATER = [
    old.length ? ` Older releases, ${esc(old[0].version)} to ${esc(old[old.length - 1].version)}, came before these runs: each was built again from its source and measured the same way afterwards, on a developer’s emulator.` : '',
    patched.length ? ` Numbers added to the measurements since, such as the delay, were also measured afterwards for the earlier runs.` : '',
    old.length || patched.length ? ' The tables mark these with an L. Builds older than 3.0 count less, so some curves start later.' : ''].join('');
  out.PERF_LATEST = `${esc(latest.version)}, <code>${shortCommit(latest.commit)}</code>, ${esc(day(latest.date))}`;
  // Before and after keeps to CI's own runs once there are any: the first of them, not 1.0
  const first = runs[Math.max(0, ciFrom(runs))];
  out.PERF_FIRST = `${esc(first.version)}, <code>${shortCommit(first.commit)}</code>, ${esc(day(first.date))}`;
  return out;
}

export const _test = {niceMax, fmt};
