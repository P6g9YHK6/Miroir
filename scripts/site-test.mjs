// Opens the website in headless Chrome and uses what can be used there: the remote control demo,
// the links within the page, and what shows without JavaScript.
//
//   node scripts/site-test.mjs        (CHROME=/path/to/chrome to choose the browser)
import {readFileSync, statSync} from 'node:fs';
import {pathToFileURL} from 'node:url';
import {openChrome} from './media/chrome.mjs';
import {build} from './media/site-perf.mjs';
import {unlinkSync, writeFileSync} from 'node:fs';

let failures = 0;
function check(name, ok, got) {
  console.log((ok ? 'ok   ' : 'FAIL ') + name + (ok ? '' : ': got ' + JSON.stringify(got)));
  if (!ok) failures++;
}
const site = new URL('../site/', import.meta.url);
const html = readFileSync(new URL('index.html', site), 'utf8');

// ---- Without JavaScript ----
check('the demo is hidden until its script runs', /<div class="try" id="try" hidden>/.test(html), null);
check('the screenshot stands in for it meanwhile', /<img class="shot" id="still"[^>]*alt="[^"]+"/.test(html), null);
const css = readFileSync(new URL('style.css', site), 'utf8');
check('hidden wins over display rules', css.includes('[hidden]{display:none!important}'), null);
check('the ripple stays still with reduced motion', /prefers-reduced-motion:reduce\)\{html\{[^}]*\}\.rip\{animation:none/.test(css), null);
const size = statSync(new URL('control.js', site)).size;
check(`control.js stays small (${size} bytes)`, size < 4096, size);
for (const [, id] of html.matchAll(/href="#([^"]+)"/g)) check(`#${id} is on the page`, html.includes(`id="${id}"`), id);

// ---- In the browser ----
// The comparison: every other solution's value says where it comes from
const compare = JSON.parse(readFileSync(new URL('compare.json', site), 'utf8'));
for (const sol of compare.solutions) for (const [row, v] of Object.entries(sol.values)) {
  if (!compare.rows.some(r => r.id === row)) check(`${sol.name}: ${row} is a row of the table`, false, row);
  if (sol.id === 'miroir') continue;
  check(`${sol.name}, ${row}: has a source`, (v.source || []).length > 0, v);
  for (const id of v.source || []) if (!compare.sources[id]) check(`${sol.name}, ${row}: source ${id} is listed`, false, id);
  if (v.ms) check(`${sol.name}, ${row}: one label per figure`, v.ms.length === (v.labels || []).length, v);
}
// The pages built from made-up runs: two releases, every curve
const keys = [...readFileSync(new URL('../scripts/media/site-perf.mjs', import.meta.url), 'utf8').matchAll(/\['((?:static|full|light)\.[\w.]+)'/g)].map(m => m[1]);
const fake = Array.from({length: 6}, (_, i) => ({commit: 'c0ffee' + i + '0'.repeat(33), date: `2026-12-2${i}T10:00:00Z`, version: i < 3 ? '3.0' : '3.1',
  values: Object.fromEntries(keys.map((k, j) => [k, 10 + i + j]))}));
const parts = build(fake, compare);
const unpublished = compare.solutions.filter(x => !x.published).map(x => x.name);
const perfPage = Object.entries(parts).reduce((t, [k, v]) => t.replaceAll(`{{${k}}}`, v), readFileSync(new URL('performance.html', site), 'utf8'));
check('the performance page has no placeholder left', !perfPage.includes('{{'), perfPage.match(/\{\{\w+\}\}/)?.[0]);
for (const [k, v] of Object.entries(parts)) for (const name of unpublished) if (v.includes('>' + name + '<') || v.includes(' ' + name + ' ')) check(`${k} leaves out ${name}, not published`, false, name);
check('the home page fills its comparison', html.includes('{{COMPARE_SHORT}}') && html.includes('{{COMPARE_SHORT_SOURCES}}'), null);
check('no runs: the page says so', build([], compare).PERF_TILES.includes('No measurements yet'), null);
// Runs measured later on another machine, then CI's: the curves break there, and before and after stays on CI's
const mixed = build(fake.map((r, i) => i < 3 ? {...r, later: true} : r), compare);
check('the curves break where the machine changes', mixed.PERF_CHARTS.includes('class="machine"') && /<path d="M[^"]*M/.test(mixed.PERF_CHARTS), null);
check('before and after compares one machine', mixed.PERF_SHIFT.includes('13 KB → 15 KB') && !mixed.PERF_SHIFT.includes('10 KB →'), mixed.PERF_SHIFT.slice(0, 300));
const perfFile = new URL('.perf-test.html', site);
writeFileSync(perfFile, perfPage);

const browser = await openChrome();
try {
  const tab = await browser.open(pathToFileURL(new URL('index.html', site).pathname).href, 1280, 900);
  await tab.until('document.readyState==="complete"');
  const js = tab.js;
  check('the demo shows, the screenshot goes', await js('!document.getElementById("try").hidden&&document.getElementById("still").hidden'), null);
  check('the apps are buttons a keyboard reaches', await js('document.querySelectorAll("#live .apps button").length'), 6);
  check('the phone shows the same apps', await js('document.querySelectorAll("#echo .apps .app").length'), 6);
  check('the phone is left out for screen readers', await js('document.getElementById("echo").getAttribute("aria-hidden")'), 'true');

  // A press lands on the phone too
  await js(`(()=>{const s=document.getElementById("live"),r=s.getBoundingClientRect();
    s.dispatchEvent(new PointerEvent("pointerdown",{bubbles:true,clientX:r.left+150,clientY:r.top+280,pointerId:1}));})()`);
  const rings = await js('[document.querySelectorAll("#live .rip").length,document.querySelectorAll("#echo .rip").length]');
  check('a press rings on the page and on the phone', rings[0] === 1 && rings[1] === 1, rings);
  const where = await js('document.querySelector("#echo .rip").style.cssText');
  check('at the same spot', /left: 150px; top: 280px/.test(where), where);

  // Typing
  await js('document.querySelector("#live [data-app=notes]").click()');
  check('Notes opens on both', await js('document.querySelector("#live .notes")!==null&&document.querySelector("#echo .notes")!==null'), null);
  check('and takes the keyboard', await js('document.activeElement===document.querySelector("#live input")'), null);
  await js('(()=>{const i=document.querySelector("#live input");i.value="milk";i.dispatchEvent(new Event("input",{bubbles:true}));})()');
  const typed = await js('document.querySelector("#echo .typed").textContent');
  check('what is typed appears on the phone', typed === 'milk', typed);
  check('and the caption says so', (await js('document.getElementById("said").textContent')).includes('Typed'), null);

  // Back, then scrolling the photos
  await js('document.querySelector(".keys button").click()');
  check('Back goes home on both', await js('document.querySelector("#live .apps")!==null&&document.querySelector("#echo .apps")!==null'), null);
  await js('document.querySelector("#live [data-app=photos]").click()');
  await js(`(()=>{const t=document.querySelector("#live .tiles");
    for(let i=0;i<5;i++)t.dispatchEvent(new PointerEvent("pointermove",{bubbles:true,buttons:1,movementY:-20}));})()`);
  const moved = await js('[document.querySelector("#live .tiles div").style.transform,document.querySelector("#echo .tiles div").style.transform]');
  check('a drag scrolls the photos on both', moved[0] === 'translateY(-100px)' && moved[1] === moved[0], moved);
  await js('document.querySelectorAll(".keys button")[1].click()');
  check('Home goes home', await js('document.querySelector("#live .apps")!==null'), null);
  check('notes typed earlier are kept', await js('(document.querySelector("#live [data-app=notes]").click(),document.querySelector("#live input").value)'), 'milk');

  // The camera section
  check('the camera section names the stream address', await js('document.querySelector("#camera .address").textContent'), 'http://miroir.local:8080/stream');
  check('and the tools it works with', await js('[...document.querySelectorAll("#camera dt")].map(d=>d.textContent).join()').then(t => /OctoPrint/.test(t) && /Home Assistant/.test(t)), null);

  // The map of what plays what: drawn by ModuleMapTest, followed by pointing at a box
  await js('new Promise(r=>{const w=()=>document.querySelector("#map svg")?r():setTimeout(w,50);w();})');
  const lit = await js('(document.querySelector("#map .n[data-k=rtsp]").dispatchEvent(new MouseEvent("mouseenter")),[...document.querySelectorAll("#map .n.on")].map(n=>n.dataset.k))');
  check('pointing at a target on the map lights its path', lit.includes('rtp') && lit.includes('sound') && !lit.includes('cast'), lit);
  await js('document.querySelector("[data-map=\'modules-light.svg\']").click()');
  await js('new Promise(r=>{const w=()=>document.querySelector("#map .n[data-k=rtsp]")?setTimeout(w,50):r();w();})');
  check('and the Light switch shows the Light map', await js('document.querySelector("#map .n[data-k=browsers]")!==null&&document.querySelector("#map .n[data-k=rtsp]")===null'), true);

  // Narrow screens: nothing wider than the screen
  await tab.resize(390, 800, 1);
  await new Promise(r => setTimeout(r, 300));
  const wide = await js('[...document.querySelectorAll("body *")].filter(e=>e.getBoundingClientRect().right>innerWidth+1&&!e.closest(".scroll,.steps ol")).map(e=>e.className||e.tagName).slice(0,5)');
  check('nothing sticks out on a phone', wide.length === 0, wide);
  await tab.close();

  // The performance page
  const perf = await browser.open(pathToFileURL(perfFile.pathname).href, 1280, 900);
  await perf.until('document.readyState==="complete"');
  const p = perf.js;
  check('every curve is drawn', await p('document.querySelectorAll(".chart path").length>=20'), null);
  check('every chart has its numbers in a table', await p('[...document.querySelectorAll(".chart")].every(c=>c.querySelector("table tbody tr"))'), null);
  check('releases are marked', await p('document.querySelectorAll(".chart .release").length>0'), null);
  check('every source number leads to its source', await p('[...document.querySelectorAll(".vs sup a, .delays sup a")].every(a=>document.querySelector(a.getAttribute("href").replace("performance.html",""))!==null)'), null);
  check('Miroir is in the comparison', await p('document.querySelector(".vs thead .us").textContent'), 'Miroir');
  for (const [, id] of perfPage.matchAll(/href="#([^"]+)"/g)) check(`#${id} is on the performance page`, perfPage.includes(`id="${id}"`), id);
  // The readout follows the keyboard
  await p('document.querySelector(".frame").focus()');
  check('a focused chart shows the newest run', await p('!document.querySelector(".tip").hidden&&document.querySelector(".tip b").textContent.startsWith("3.1")'), null);
  await p('document.querySelector(".frame").dispatchEvent(new KeyboardEvent("keydown",{key:"Home",bubbles:true}))');
  check('Home goes to the first run', await p('document.querySelector(".tip b").textContent.startsWith("3.0")'), null);
  await perf.resize(390, 800, 1);
  await new Promise(r => setTimeout(r, 300));
  const wider = await p('[...document.querySelectorAll("body *")].filter(e=>e.getBoundingClientRect().right>innerWidth+1&&!e.closest(".scroll")).map(e=>e.className||e.tagName).slice(0,5)');
  check('nothing sticks out of the performance page on a phone', wider.length === 0, wider);
  await perf.close();
} finally {
  await browser.close();
  unlinkSync(perfFile);
}
if (failures) { console.log(`${failures} failed`); process.exit(1); }
console.log('All site checks passed');
