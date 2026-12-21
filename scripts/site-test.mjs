// Opens the website in headless Chrome and uses what can be used there: the remote control demo,
// the links within the page, and what shows without JavaScript.
//
//   node scripts/site-test.mjs        (CHROME=/path/to/chrome to choose the browser)
import {readFileSync, statSync} from 'node:fs';
import {pathToFileURL} from 'node:url';
import {openChrome} from './media/chrome.mjs';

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

  // Narrow screens: nothing wider than the screen
  await tab.resize(390, 800, 1);
  await new Promise(r => setTimeout(r, 300));
  const wide = await js('[...document.querySelectorAll("body *")].filter(e=>e.getBoundingClientRect().right>innerWidth+1&&!e.closest(".scroll,.steps ol")).map(e=>e.className||e.tagName).slice(0,5)');
  check('nothing sticks out on a phone', wide.length === 0, wide);
  await tab.close();
} finally {
  await browser.close();
}
if (failures) { console.log(`${failures} failed`); process.exit(1); }
console.log('All site checks passed');
