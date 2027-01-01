// Opens the real viewer page in headless Chrome against a stand-in for the phone, and checks what
// people do there: tooltips and keys, remote control, black bars, copying, pausing and moving.
// Also whether the pages can be used with a keyboard, a screen reader or little motion.
//
//   node scripts/viewer-page-test.mjs        (CHROME=/path/to/chrome to choose the browser)
import {spawn, spawnSync} from 'node:child_process';
import {createHash} from 'node:crypto';
import {existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {createServer} from 'node:http';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {gunzipSync} from 'node:zlib';

const sleep = ms => new Promise(r => setTimeout(r, ms));
let failures = 0;
function check(name, ok, got) {
  console.log((ok ? 'ok   ' : 'FAIL ') + name + (ok ? '' : ': got ' + JSON.stringify(got)));
  if (!ok) failures++;
}
const same = (name, got, want) => check(name, JSON.stringify(got) === JSON.stringify(want), got);

// ---- The phone ----

// Every text is its own name, so the checks don't depend on the wording
const page = readFileSync(new URL('../app/src/main/assets/viewer.html', import.meta.url), 'utf8')
  .replace('{{I18N}}', 'new Proxy({},{get:function(o,k){return k;}})')
  .replace('{{PIN}}', "''").replace('{{LANGS}}', '[["en","English"]]').replace('{{LANG_CHOICE}}', "''")
  .replaceAll('{{LANG}}', 'en');
if (page.includes('{{')) throw new Error('the page has a placeholder this test does not fill in');

// The page that asks for the PIN, as it looks after a wrong one
const login = readFileSync(new URL('../app/src/main/assets/login.html', import.meta.url), 'utf8')
  .replaceAll('{{LANG}}', 'en').replaceAll('{{DISABLED}}', '').replace('{{LANG_FIELD}}', '')
  .replace(/\{\{(\w+)\}\}/g, (m, name) => name.toLowerCase());

const vrScript = readFileSync(new URL('../app/src/main/assets/vr.js', import.meta.url));

const FEATURES = ['touch', 'text', 'keys', 'back', 'home', 'recents', 'notifications', 'volume_down', 'volume_up', 'rotate', 'screen', 'power'];
let jpeg = null, got = [], control = null, locked = false, probed = false, features = FEATURES, pingsGone = false, eventsLate = false, pinged = '', streamed = '';
const events = new Set();
const session = {type: 'session', id: 1, w: 1280, h: 720, sw: 1080, sh: 1920, video: 'mjpeg', audio: 'none'};
const push = event => { for (const r of events) r.write('data:' + JSON.stringify(event) + '\n\n'); };
const say = message => {
  const d = Buffer.from(JSON.stringify(message));
  control.write(Buffer.concat([Buffer.from(d.length < 126 ? [0x81, d.length] : [0x81, 126, d.length >> 8, d.length & 255]), d]));
};
function phone() {
  const server = createServer((req, res) => {
    const path = req.url.split('?')[0];
    if (path === '/') { res.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'}); res.end(page); }
    else if (path === '/vr.js') { res.writeHead(200, {'Content-Type': 'text/javascript'}); res.end(vrScript); }
    else if (path === '/login') { res.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'}); res.end(login); }
    else if (path === '/ping') {
      if (pingsGone) { req.socket.destroy(); return; }
      if (req.headers['x-miroir-probe']) probed = true;
      pinged = req.url;
      res.writeHead(locked ? 403 : 204); res.end();
    }
    else if (path === '/events') {
      res.writeHead(200, {'Content-Type': 'text/event-stream'});
      events.add(res); res.on('close', () => events.delete(res));
      setTimeout(() => res.write('data:' + JSON.stringify(session) + '\n\n'), eventsLate ? 1500 : 0);
    } else if (path === '/stream') {
      streamed = req.url;
      res.writeHead(200, {'Content-Type': 'multipart/x-mixed-replace; boundary=frame'});
      const frame = () => { res.write(`--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.length}\r\n\r\n`); res.write(jpeg); res.write('\r\n'); };
      frame(); const timer = setInterval(frame, 200); res.on('close', () => clearInterval(timer));
    } else { res.writeHead(404); res.end(); }
  });
  server.on('upgrade', (req, socket) => {
    const accept = createHash('sha1').update(req.headers['sec-websocket-key'] + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
    socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ' + accept + '\r\n\r\n');
    control = socket;
    let data = Buffer.alloc(0);
    socket.on('error', () => {});
    socket.on('data', chunk => {
      data = Buffer.concat([data, chunk]);
      while (data.length >= 6) {
        let n = data[1] & 127, at = 2;
        if (n === 126) { n = data.readUInt16BE(2); at = 4; }
        if (data.length < at + 4 + n) return;
        const body = Buffer.from(data.subarray(at + 4, at + 4 + n)).map((b, i) => b ^ data[at + i % 4]);
        const op = data[0] & 15;
        data = data.subarray(at + 4 + n);
        if (op !== 1) continue;
        const m = JSON.parse(Buffer.from(body).toString());
        if (m.t === 'start') say({state: 'on', grant: 'g', features}); else got.push(m);
      }
    });
  });
  return new Promise(r => server.listen(0, '127.0.0.1', () => r(server)));
}

// ---- The browser ----

const chrome = process.env.CHROME || ['google-chrome', 'chromium', 'chromium-browser'].find(c => spawnSync(c, ['--version']).status === 0);
if (!chrome) throw new Error('no Chrome found');
const profile = mkdtempSync(join(tmpdir(), 'viewer-page-'));
const browser = spawn(chrome, ['--headless=new', '--no-sandbox', '--disable-gpu', '--enable-unsafe-swiftshader', '--window-size=1280,800', '--no-first-run',
  // Plain HTTP to a name is what most viewers have; browsers only trust localhost without HTTPS
  '--host-resolver-rules=MAP phone.test 127.0.0.1', '--remote-debugging-pipe', '--user-data-dir=' + profile, 'about:blank'],
  {stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe']});
let last = 0, rest = '';
const waiting = {}, thrown = [];
browser.stdio[4].setEncoding('utf8').on('data', chunk => {
  const parts = (rest + chunk).split('\0'); rest = parts.pop();
  for (const part of parts) {
    const m = JSON.parse(part);
    if (m.method === 'Runtime.exceptionThrown') thrown.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
    if (waiting[m.id]) { waiting[m.id](m); delete waiting[m.id]; }
  }
});
const send = (method, params = {}, sessionId) => new Promise((ok, bad) => {
  const id = ++last;
  waiting[id] = m => m.error ? bad(new Error(method + ': ' + m.error.message)) : ok(m.result);
  browser.stdio[3].write(JSON.stringify({id, method, params, sessionId}) + '\0');
});
let tab;
const js = async expression => {
  const r = await send('Runtime.evaluate', {expression, awaitPromise: true, returnByValue: true}, tab);
  if (r.exceptionDetails) throw new Error(expression + ': ' + r.exceptionDetails.exception?.description);
  return r.result.value;
};
async function until(expression, ms = 6000) {
  for (const end = Date.now() + ms; Date.now() < end; await sleep(50)) if (await js(expression).catch(() => false)) return true;
  return false;
}
const mouse = (type, x, y, button = 'none') => send('Input.dispatchMouseEvent', {type, x, y, button, clickCount: button === 'none' ? 0 : 1}, tab);
async function click(x, y) { await mouse('mouseMoved', x, y); await mouse('mousePressed', x, y, 'left'); await mouse('mouseReleased', x, y, 'left'); await sleep(100); }
const middle = async selector => JSON.parse(await js(`JSON.stringify((r=>[r.x+r.width/2,r.y+r.height/2])(document.querySelector(${JSON.stringify(selector)}).getBoundingClientRect()))`));
const ALT_SHIFT = 9;
async function key(name, code, vk, modifiers = 0) {
  const typed = name.length === 1 && !modifiers;
  const e = {key: name, code, modifiers, windowsVirtualKeyCode: vk};
  await send('Input.dispatchKeyEvent', {type: typed ? 'keyDown' : 'rawKeyDown', ...e, ...(typed ? {text: name} : {})}, tab);
  await send('Input.dispatchKeyEvent', {type: 'keyUp', ...e}, tab);
  await sleep(80);
}
const letter = (c, modifiers = 0) => key(modifiers ? c.toUpperCase() : c, 'Key' + c.toUpperCase(), c.toUpperCase().charCodeAt(0), modifiers);
const toast = () => js('toastEl.className.indexOf("show")<0?"":toastEl.textContent');
async function tooltips() {
  const found = {};
  for (const id of JSON.parse(await js('JSON.stringify([...document.querySelectorAll("#dock button[data-tip]")].filter(b=>b.offsetParent).map(b=>b.id?"#"+b.id:"[data-btn="+b.dataset.btn+"]"))'))) {
    await mouse('mouseMoved', ...await middle(id));
    await sleep(60);
    found[id.replace(/^#|^\[data-btn=|\]$/g, '')] = await js(`(function(){var e=$("tip"),r=e.getBoundingClientRect();
      if(!e.classList.contains("show")||!e.firstChild)return "no tooltip";
      if(r.left<0||r.right>innerWidth||r.top<0||r.bottom>innerHeight)return "off screen";
      return [...e.querySelectorAll("kbd")].map(function(k){return k.textContent;}).join("+")||"no key";})()`);
  }
  await mouse('mouseMoved', 640, 300);
  return found;
}

// ---- Accessibility ----

// axe-core, the usual checker for WCAG. Only used here, so it's fetched rather than kept in the repository.
let axe;
const AXE = {version: '4.14.1', sha512: 'FHfa+lmNjQZfJz1q8wKqIDwC6DExcHt/pkjNQb09a3NPjCKg2rhu5qb2S4r76ASyFNNtuFooJpZe37OgudVGtQ=='};
async function axeSource() {
  const file = join(tmpdir(), `axe-core-${AXE.version}.tgz`);
  const good = data => createHash('sha512').update(data).digest('base64') === AXE.sha512;
  let tgz = existsSync(file) ? readFileSync(file) : null;
  if (!tgz || !good(tgz)) {
    const r = await fetch(`https://registry.npmjs.org/axe-core/-/axe-core-${AXE.version}.tgz`);
    if (!r.ok) throw new Error('axe-core: HTTP ' + r.status);
    tgz = Buffer.from(await r.arrayBuffer());
    if (!good(tgz)) throw new Error("axe-core isn't the file this test expects");
    writeFileSync(file, tgz);
  }
  // A tar is a 512-byte header and the content, rounded up to 512, for each file
  for (let tar = gunzipSync(tgz), at = 0; at < tar.length && tar[at];) {
    const name = tar.toString('utf8', at, at + 100).replace(/\0.*$/s, ''), size = parseInt(tar.toString('utf8', at + 124, at + 136), 8);
    if (name === 'package/axe.min.js') return tar.toString('utf8', at + 512, at + 512 + size);
    at += 512 + Math.ceil(size / 512) * 512;
  }
  throw new Error('no axe.min.js in axe-core');
}
async function accessible(what) {
  await js('window.axe?0:(0,eval)(' + JSON.stringify(axe) + '),0');
  const found = JSON.parse(await js(`axe.run({runOnly:["wcag2a","wcag2aa","wcag21a","wcag21aa","wcag22aa","best-practice"]})
    .then(function(r){return JSON.stringify(r.violations.map(function(v){return v.id+": "+v.nodes.map(function(n){return n.target.join(" ");}).join(", ");}));})`));
  same('axe finds nothing ' + what, found, []);
}

// ---- The checks ----

const server = await phone(), other = await phone();
let watchdog;
const guard = (ms, what) => {
  clearTimeout(watchdog);
  watchdog = setTimeout(() => { console.log('FAIL ' + what); browser.kill(); process.exit(1); }, ms);
};
// A browser's first start on a fresh runner takes from seconds to most of a minute: timed apart
guard(120000, 'the browser took too long to start');
try {
  axe = await axeSource();
  const {targetId} = await send('Target.createTarget', {url: 'about:blank'});
  guard(90000, 'the test took too long');
  tab = (await send('Target.attachToTarget', {targetId, flatten: true})).sessionId;
  await send('Runtime.enable', {}, tab);
  // The same computer everywhere: not a Mac, where the keys differ, and one that claims to have no
  // mouse until it's used, like some browsers do
  await send('Page.enable', {}, tab);
  await send('Page.addScriptToEvaluateOnNewDocument', {source: `Object.defineProperty(navigator,"platform",{get:function(){return "Linux x86_64";}});
    window.matchMedia=(function(real){return function(q){return q==="(pointer:fine)"?{matches:false}:real.call(window,q);};})(window.matchMedia);
    window.keysFor={};if(navigator.mediaSession){var real=navigator.mediaSession.setActionHandler.bind(navigator.mediaSession);
      navigator.mediaSession.setActionHandler=function(k,f){keysFor[k]=f;real(k,f);};}`}, tab);
  jpeg = Buffer.from((await js('(function(){var c=document.createElement("canvas");c.width=1280;c.height=720;c.getContext("2d").fillRect(0,0,1280,720);return c.toDataURL("image/jpeg");})()')).split(',')[1], 'base64');
  await send('Page.navigate', {url: `http://phone.test:${server.address().port}/`}, tab);
  check('the picture shows', await until('typeof live!=="undefined"&&live&&img.naturalWidth===1280&&phoneRatio>0'));
  same('the page is on plain HTTP', await js('window.isSecureContext'), false);
  // Fit the largest viewer: the page says how big it draws the picture, for its stream
  const view = (streamed.match(/[?&]view=(\w+)/) || [])[1];
  const fits = async re => { for (let i = 0; i < 30; i++) { if (re.test(pinged)) return true; await sleep(100); } return false; };
  check('the stream and the pings name this visit, with how big it draws the picture',
    !!view && await fits(new RegExp(`[?&]view=${view}&fit=1280x720x\\d+\\.\\d{3}$`)), pinged);
  await js('lastPing={fitted:true},snapshot(),0');
  check('saving a picture sent smaller asks for the whole one', await fits(/&fit=full$/), pinged);
  check('and then says its size again', await until('!wantFull', 5000) && await fits(/&fit=1280x720x/), pinged);
  // A proxy that holds the events back: the pings still answer, so the picture stays
  const src = await js('img.getAttribute("src")');
  await js('lastSse=Date.now()-16000,0');
  await sleep(4000);
  check('events a proxy holds back reconnect, and leave the picture alone',
    await js(`Date.now()-lastSse<4000&&img.getAttribute("src")===${JSON.stringify(src)}&&live&&!vTimer`));
  check('and the status stays green', await until('!dot.className', 3000));
  // Pings gone too: the connection is dead, the picture reconnects
  pingsGone = true;
  await js('lastSse=Date.now()-16000,lastPingOk=Date.now()-9000,0');
  check('with the pings gone too, the picture reconnects', await until(`img.getAttribute("src")!==${JSON.stringify(src)}`, 5000));
  pingsGone = false;
  await until('live&&veil.hidden&&!dot.className', 8000);
  // Back another time: the picture is asked for as on the last visit, before the events answer
  eventsLate = true;
  await send('Page.reload', {}, tab);
  check('a page opened again asks for the picture before the events answer',
    await until('typeof session!=="undefined"&&session.id===-1&&/\\/stream/.test(img.getAttribute("src")||"")', 1400));
  const early = await js('img.getAttribute("src")');
  check('and the events then keep it', await until('session.id===1&&live', 4000) && await js(`!vTimer&&img.getAttribute("src")===${JSON.stringify(early)}`));
  eventsLate = false;

  // Watching
  await accessible('while watching');
  await key('Tab', 'Tab', 9);
  const stops = [];
  for (let i = 0; i < 8; i++) {
    const at = await js('(function(e){return e===document.body?"":(e.id||e.dataset.btn)+(getComputedStyle(e).outlineStyle==="none"?" without an outline":"");})(document.activeElement)');
    if (!at || stops.includes(at)) break;
    stops.push(at);
    await key('Tab', 'Tab', 9);
  }
  same('Tab reaches every button, and shows where it is', stops, ['btn-ctl', 'btn-snap', 'btn-settings', 'btn-fs']);
  await js('$("btn-snap").focus(),0');
  await key('Shift', 'ShiftLeft', 16);
  await sleep(3400);
  check('the controls stay while the keyboard is on them', await js('!app.classList.contains("idle")'));
  await js('document.activeElement.blur(),0');
  check('and step aside after', await until('app.classList.contains("idle")'));
  await mouse('mouseMoved', 640, 300);
  same('every button has a tooltip and a key', await tooltips(),
    {'btn-ctl': 'C', 'btn-sound': 'no key', 'btn-snap': 'S', 'btn-settings': 'O', 'btn-fs': 'F'});
  await letter('o');
  check('O opens the settings', await js('$("panel").classList.contains("open")'));
  await accessible('in the settings');
  await js('$("letters").click(),0');
  await key('Escape', 'Escape', 27);
  await letter('d');
  check('letters do nothing once turned off', !await js('$("drawer").classList.contains("open")'));
  await letter('o', ALT_SHIFT);
  check('but work with Alt+Shift', await js('$("panel").classList.contains("open")'));
  await js('$("letters").click(),0');
  await key('Escape', 'Escape', 27);
  check('Esc closes them', !await js('$("panel").classList.contains("open")'));
  await letter('d');
  check('D opens the diagnostics', await js('$("drawer").classList.contains("open")'));
  same('and the keyboard goes there', await js('document.activeElement.id'), 'close-log');
  await js('addEvent({level:"ERROR",source:"Test",msg:"An error"}),0');
  const beat = {type: 'ping', fps: 24, viewers: 1, target: 30, kbps: 4200, frameBytes: 17000, auto: true, quality: 70,
    setQuality: 80, percent: 75, setPercent: 100, setFps: 30, busy: 40, locks: 4};
  push(beat); push(beat);
  await until('$("g-data-v").textContent.includes("4.2")');
  check('the graphs fill in from the heartbeat', await js('G.fps.length>=2&&G.mbps[G.mbps.length-1]===4.2'));
  check('the stream table says what auto keeps', await js('$("kv-stream").textContent.includes("locked")'));
  check('without the phone sharing, its table says why it is empty',
    await js('$("kv-phone").hidden&&!$("phone-private").hidden'));
  push({...beat, phone: {battery: 81, charging: true, temp: 33.5, thermal: 1, rssi: -54, link: 866, address: '192.168.1.20', port: 8080}});
  await until('!$("kv-phone").hidden');
  check('and when it shares, the battery and Wi-Fi show',
    await js('$("kv-phone").textContent.includes("81%")&&$("kv-phone").textContent.includes("-54 dBm")'));
  check('without sharing, nobody else is listed', await js('$("watching-box").hidden'));
  push({...beat, phone: {battery: 81}, watching: [
    {device: 'Chrome · Windows', address: '192.168.1.20', via: null, format: 'MJPEG', secs: 65, control: true, you: true},
    {device: 'VLC', address: '192.168.1.30', via: '10.0.0.2', format: 'H.264', secs: 5, control: false, you: false}]});
  await until('!$("watching-box").hidden');
  const watching = await js('$("kv-watching").textContent');
  check('with sharing, who watches is listed', watching.includes('192.168.1.20') && watching.includes('1:05') && watching.includes('VLC'));
  check('this browser is marked, and who has control', watching.includes('(you)') && watching.includes('has_control'));
  check('a viewer behind a proxy says so', watching.includes('via'));
  check('the bottom bar has no little graphs any more', await js('!document.querySelector("#dock canvas")'));
  await accessible('in the diagnostics');
  await letter('d');
  check('and closes them', !await js('$("drawer").classList.contains("open")'));
  await js('$("btn-snap").focus(),0');
  await letter('d');
  await key('Escape', 'Escape', 27);
  same('closing them goes back to where one was', await js('document.activeElement.id'), 'btn-snap');
  await js('document.activeElement.blur(),0');
  await key('ы', 'KeyO', 79);
  check('keys work on a Cyrillic layout', await js('$("panel").classList.contains("open")'));
  await key('Escape', 'Escape', 27);

  // The control button is always there, and says what's missing
  for (const why of ['disabled', 'permission', 'debugging_off', 'connecting', 'not_found', 'unpaired', 'unsupported']) {
    push({type: 'control', on: false, why});
    await until(`ctl.why==="${why}"`);
    await click(...await middle('#btn-ctl'));
    same(`control explains "${why}"`, [await js('!!btnCtl.offsetParent'), await js('ctl.state'), await toast()], [true, 'off', 'why_' + why]);
  }
  push({type: 'control', on: true, why: ''});
  push({type: 'pause', on: true});
  check('pausing on the phone shows here', await until('paused&&!veil.hidden'));
  await accessible('while paused');
  await js('btnCtl.click()');
  same('control waits while paused', await toast(), 'why_paused');
  push({type: 'pause', on: false});
  check('and resuming shows the picture again', await until('!paused&&veil.hidden'));
  push({type: 'screen', off: true});
  check('the phone\'s screen going off says so', await until('screenOff&&!veil.hidden&&veilTitle.textContent==="screen_off"'));
  push({type: 'pause', on: true});
  push({type: 'pause', on: false});
  check('and still says so after a pause', await until('!paused&&!veil.hidden&&veilTitle.textContent==="screen_off"'));
  push({type: 'screen', off: false});
  check('and the picture is back once it\'s on', await until('!screenOff&&veil.hidden'));
  // A tab left hidden lets the video go; back in view, it comes back
  await js('Object.defineProperty(document,"hidden",{configurable:true,get:function(){return true;}});document.dispatchEvent(new Event("visibilitychange"));sleepVideo();1');
  check('a hidden tab lets the video go', await until('sleeping&&!img.getAttribute("src")'));
  await js('delete document.hidden;document.dispatchEvent(new Event("visibilitychange"));1');
  check('and takes it back once shown', await until('!sleeping&&/\\/stream/.test(img.getAttribute("src")||"")'));

  // Controlling
  await letter('c');
  check('C starts control', await until('ctl.state==="on"'));
  await accessible('while controlling');
  // The less used phone buttons are in the More menu: open, so they're counted too
  await js('$("btn-more").click()');
  const keys = await tooltips();
  await js('$("btn-more").click()');
  // An open menu hides its own button's tooltip
  keys['btn-more'] = (await tooltips())['btn-more'];
  // The snapshot makes room for the phone's buttons
  same('every button still has a key', [Object.keys(keys).length, Object.entries(keys).filter(([id, k]) => !/^Alt\+Shift\+.$/.test(k) && id !== 'btn-sound').map(String)], [4 + 11, []]);
  got = [];
  for (const c of 'anrxbh') await letter(c, ALT_SHIFT);
  await key('ArrowUp', 'ArrowUp', 38, ALT_SHIFT);
  same('Alt+Shift and a letter press the phone\'s buttons', got.map(m => m.name), ['recents', 'notifications', 'rotate', 'screen', 'back', 'home', 'volume_up']);
  got = [];
  await letter('p', ALT_SHIFT);
  same('power asks first', [got.length, await toast()], [0, 'power_confirm']);
  await letter('p', ALT_SHIFT);
  same('then does it', got.map(m => m.name), ['power']);
  same('the keyboard button shows that typing goes to the phone', await js('$("btn-kbd").getAttribute("aria-pressed")'), 'true');
  await click(...await middle('#btn-kbd'));
  same('and says how to type', [await toast(), await js('$("btn-kbd").getAttribute("aria-pressed")')], ['typing', 'true']);
  got = [];
  for (const c of 'mcs') await letter(c);
  same('plain letters are typed on the phone', [got.map(m => m.t + ' ' + m.text), await js('ctl.state')], [['text m', 'text c', 'text s'], 'on']);

  // 1280x720 streamed from an upright 1080x1920 phone: 405 pixels of phone between two black bars
  const at = async (x, y) => JSON.parse(await js(`JSON.stringify((function(r){var k=Math.min(r.width/1280,r.height/720);
    return [r.x+r.width/2+(${x}-.5)*405*k,r.y+r.height/2+(${y}-.5)*720*k];})(img.getBoundingClientRect()))`));
  got = [];
  await click(...await at(.25, .4));
  same('a click lands where it was aimed', got.filter(m => m.t === 'touch').map(m => [m.a, Math.round(m.x * 100), Math.round(m.y * 100)]), [[0, 25, 40], [1, 25, 40]]);
  got = [];
  await click(...await at(-.3, .4));
  same('a click on a black bar does nothing', got, []);
  push({type: 'orient', w: 1280, h: 720, sw: 1920, sh: 1080});
  await until('phoneRatio>1.7');
  await click(...await at(-.3, .4));
  same('turning the phone takes the bars away', got.filter(m => m.t === 'touch').length, 2);

  // Copying on the phone. Pages on plain HTTP may only copy right after a click.
  await js('document.addEventListener("copy",function(e){window.clip=e.target.value;});0');
  await click(...await at(.5, .5));
  say({clip: 'right after a click'});
  check('text copied on the phone is copied here', await until('window.clip==="right after a click"&&toastEl.textContent==="copied_here"'), await toast());
  await sleep(5500);
  say({clip: 'much later'});
  check('later, the page offers to copy', await until('!!toastEl.querySelector(".copy")'));
  same('without doing it yet', await js('window.clip'), 'right after a click');
  await click(...await middle('#toast .copy'));
  check('and one click does it', await until('window.clip==="much later"'));

  await letter('c', ALT_SHIFT);
  same('Alt+Shift+C ends control', [await js('ctl.state'), await js('$("btn-kbd").getAttribute("aria-pressed")')], ['off', 'false']);

  // The camera instead of the screen: control is the camera menu, and nothing else
  features = ['camera'];
  const camera = {type: 'camera', on: true, torch: false, light: true, focus: true, zoom: 0, zmin: 1, zmax: 8};
  push(camera);
  await until('cam.on');
  same('the camera menu waits for control', await js('camWrap.offsetParent===null'), true);
  await letter('c');
  check('taking control shows the camera button', await until('ctl.state==="on"&&camWrap.offsetParent!==null'));
  same('and no phone buttons', await js('[...document.querySelectorAll("#nav [data-btn]")].filter(b=>b.offsetParent).length'), 0);
  await letter('v', ALT_SHIFT);
  check('Alt+Shift+V opens the camera menu', await until('camMenu.classList.contains("open")'));
  await accessible('with the camera menu open');
  got = [];
  await click(...await middle('#cam-torch'));
  await click(...await middle('#cam-in'));
  same('the menu asks the phone', got.map(m => JSON.stringify(m)), ['{"torch":true,"t":"camera"}', '{"zoom":0.1,"t":"camera"}']);
  same('and shows what the phone says, not what it asked', await js('$("cam-torch").getAttribute("aria-pressed")'), 'false');
  push({...camera, torch: true, zoom: 0.5});
  check('the phone\'s answer shows', await until('$("cam-torch").getAttribute("aria-pressed")==="true"'));
  same('with the zoom as a ratio', await js('$("cam-x").textContent'), '2.8\u00d7');
  push({...camera, light: false});
  check('a lens without a light says so', await until('$("cam-torch").disabled&&$("cam-torch").querySelector("small").textContent==="cam_no_torch"'));
  same('one camera has nothing to swap', await js('$("cam-swap").offsetParent===null'), true);
  push({...camera, two: true});
  check('two cameras offer Swap', await until('$("cam-swap").offsetParent!==null'));
  got = [];
  await click(...await middle('#cam-swap'));
  same('which asks the phone to swap them', got.map(m => m.swap), [true]);
  await accessible('with two cameras');
  push(camera);
  got = [];
  await click(...await middle('#cam-restart'));
  same('restart asks first', [got.length, await js('camRestart.querySelector("span").textContent')], [0, 'cam_restart_confirm']);
  await click(...await middle('#cam-restart'));
  same('then does it', got.map(m => m.restart), [true]);
  got = [];
  await js('$("btn-cam").click()');
  await click(...await middle('#cam-pause'));
  same('the privacy pause too', got.map(m => m.pause), [true]);
  push({type: 'pause', on: true});
  check('and the menu stays to lift it', await until('paused&&$("cam-pause").getAttribute("aria-pressed")==="true"&&camWrap.offsetParent!==null'));
  push({type: 'pause', on: false});
  await letter('c', ALT_SHIFT);
  check('giving control back hides the camera button', await until('ctl.state==="off"&&camWrap.offsetParent===null'));
  features = FEATURES;

  // A TV: its remote in place of the phone's touch, Recents and notifications
  features = ['text', 'back', 'home', 'volume_down', 'volume_up', 'up', 'down', 'left', 'right', 'select', 'play_pause'];
  await letter('c');
  check('a TV offers its remote', await until('ctl.state==="on"&&$("tv-wrap").offsetParent!==null'));
  same('and no Recents', await js('document.querySelector(\'#nav [data-btn="recents"]\').offsetParent'), null);
  await click(...await middle('#btn-tv'));
  check('the remote opens', await until('$("tv").classList.contains("open")'));
  await accessible('with the TV remote open');
  got = [];
  await js('[...$("tv").querySelectorAll("button")].forEach(b=>b.click());0');
  // The last ones can still be on their way
  for (let i = 0; i < 40 && got.length < 8; i++) await new Promise(r => setTimeout(r, 50));
  same('each key asks the TV', got.map(m => m.name), ['up', 'left', 'select', 'right', 'down', 'play_pause', 'volume_down', 'volume_up']);
  same('the arrows have names', await js('[...$("tv").querySelectorAll(".x button")].map(b=>b.getAttribute("aria-label"))'), ['dpad_up', 'dpad_left', 'OK', 'dpad_right', 'dpad_down']);
  got = [];
  await js('kbd.focus();0');
  await key('ArrowUp', 'ArrowUp', 38);
  await key('Enter', 'Enter', 13);
  await key('Escape', 'Escape', 27);
  same('arrows, Enter and Escape are the remote\'s', got.map(m => m.name), ['up', 'select', 'back']);
  await letter('c', ALT_SHIFT);
  check('giving control back hides the remote', await until('ctl.state==="off"&&$("tv-wrap").offsetParent===null'));
  features = FEATURES;
  got = [];
  await letter('c');
  await until('ctl.state==="on"');
  same('a phone has no remote', await js('$("tv-wrap").offsetParent'), null);
  await js('kbd.focus();0');
  await key('ArrowUp', 'ArrowUp', 38);
  same('and its arrows stay keys', got.map(m => m.t + ':' + (m.key || m.name)), ['key:ArrowUp']);
  await letter('c', ALT_SHIFT);
  await until('ctl.state==="off"');

  // Headset view: the picture once per eye, bent for the lenses, from a script fetched on first use
  const black = jpeg;
  jpeg = Buffer.from((await js('(function(){var c=document.createElement("canvas");c.width=1280;c.height=720;var g=c.getContext("2d");g.fillStyle="#f00";g.fillRect(0,0,640,720);g.fillStyle="#00f";g.fillRect(640,0,640,720);return c.toDataURL("image/jpeg");})()')).split(',')[1], 'base64');
  await sleep(600);
  same('the settings offer the headset view', await js('$("btn-vr").hidden'), false);
  same('its code is not loaded yet', await js('typeof VR'), 'undefined');
  await letter('g');
  check('G turns it on', await until('typeof VR==="function"&&VR.on()&&!!$("vr")'));
  await sleep(500);
  const eyes = await js(`(function(){var c=$("vr"),g=c.getContext("webgl"),w=c.width,h=c.height,p=new Uint8Array(4);
    function at(x,y){g.readPixels(Math.round(x),Math.round(h-y),1,1,g.RGBA,g.UNSIGNED_BYTE,p);return p[0]>150&&p[2]<100?"red":p[2]>150&&p[0]<100?"blue":p[0]+p[1]+p[2]<30?"black":"other";}
    return [at(w*.2,h/2),at(w*.3,h/2),at(w*.7,h/2),at(w*.8,h/2),at(2,2),at(w-2,h-2)];})()`);
  same('each eye shows the whole picture, with black around it', eyes, ['red', 'blue', 'red', 'blue', 'black', 'black']);
  await click(...await middle('#vr'));
  check('a tap shows its settings', await until('!$("vr-bar").hidden'));
  await accessible('with the headset settings open');
  const lens = await js('$("vr-bar").querySelector("button").textContent');
  await js('$("vr-bar").querySelector("button").click();0');
  check('the lens button picks another viewer', (await js('$("vr-bar").querySelector("button").textContent')) !== lens);
  same('and remembers it', await js('JSON.parse(localStorage.getItem("miroir.vr")).lens'), 2);
  await js('$("vr-bar").querySelector("button").click();$("vr-bar").querySelector("button").click();0');
  await key('Escape', 'Escape', 27);
  check('Escape leaves it', await until('!VR.on()&&!$("vr")'));
  // A browser with WebGL turned off, as IronFox has it: both eyes still, without the lenses
  await js('window.realContext=HTMLCanvasElement.prototype.getContext;HTMLCanvasElement.prototype.getContext=function(k,o){return k==="webgl"?null:realContext.call(this,k,o);};window.VR=undefined;0');
  await letter('g');
  check('without WebGL it still turns on', await until('typeof VR==="function"&&VR.on()&&!!$("vr")'));
  check('and says the lenses are not undone', await until('toastEl.textContent==="vr_none"'));
  await sleep(500);
  same('each eye shows the picture as it is', await js(`(function(){var c=$("vr"),g=c.getContext("2d"),w=c.width,h=c.height;
    function at(x,y){var p=g.getImageData(Math.round(x),Math.round(y),1,1).data;return p[0]>150&&p[2]<100?"red":p[2]>150&&p[0]<100?"blue":p[0]+p[1]+p[2]<30?"black":"other";}
    return [at(w*.2,h/2),at(w*.3,h/2),at(w*.7,h/2),at(w*.8,h/2),at(2,2)];})()`), ['red', 'blue', 'red', 'blue', 'black']);
  same('and offers no lens choice', await js('$("vr-bar").querySelector("button").hidden'), true);
  await key('Escape', 'Escape', 27);
  check('Escape leaves that too', await until('!VR.on()&&!$("vr")'));
  await js('HTMLCanvasElement.prototype.getContext=realContext;0');
  jpeg = black;

  // A media player for the system: keys, headphones, notification and lock screen
  check('after a click the page takes the media keys', await until('presence&&!presence.paused&&keysFor.play&&keysFor.pause&&keysFor.stop'));
  check('the lock screen shows the stream', await until('(navigator.mediaSession.metadata||{}).artwork&&navigator.mediaSession.metadata.artwork[0].src.indexOf("data:image/jpeg")===0', 7000));
  await js('keysFor.pause(),0');
  check('Pause holds this viewer on its last picture', await until('held&&!veil.hidden&&img.src.indexOf("data:")===0&&navigator.mediaSession.playbackState==="paused"'));
  await sleep(1200);
  same('and says so, not Live', await js('stxt.textContent'), await js('t("paused_here")'));
  await js('keysFor.play(),0');
  check('Play brings it back live', await until('!held&&veil.hidden&&img.src.indexOf("/stream")>0&&navigator.mediaSession.playbackState==="playing"'));
  await js('keysFor.stop(),0');
  await click(...await middle('#veil'));
  check('Stop holds it too, and a click on the picture brings it back', await until('!held&&veil.hidden&&img.src.indexOf("/stream")>0'));
  same('the phone only notices as a viewer that left and came back', thrown, []);
  // The app in front on the phone, when the phone shares it
  push({type: 'ping', viewers: 1, app: 'YouTube'});
  check('the tab and the media notification name the app in front', await until('document.title.indexOf("| YouTube · Miroir")>0&&navigator.mediaSession.metadata.title==="YouTube"'));
  push({type: 'ping', viewers: 1});
  check('and stop when the phone stops sharing it', await until('/ \| Miroir$/.test(document.title)&&navigator.mediaSession.metadata.title==="Miroir"'));

  push({type: 'moved', from: server.address().port, port: other.address().port, https: false});
  check('the page follows the phone to a new port', await until(`location.port==="${other.address().port}"&&typeof live!=="undefined"&&live`, 10000));
  const moving = 'document.getAnimations().filter(function(a){return a.playState==="running";}).length';
  await send('Emulation.setEmulatedMedia', {features: [{name: 'prefers-reduced-motion', value: 'reduce'}]}, tab);
  await js('btnCtl.classList.add("wait"),$("veil").hidden=false,0');
  await sleep(100);
  same('nothing moves for people who asked for that', await js(moving), 0);
  // A PIN turned on: the page asks for it, and opens the stream once the PIN is off again
  locked = true;
  await send('Page.navigate', {url: `http://phone.test:${server.address().port}/login?pin=1`}, tab);
  await until('document.readyState==="complete"&&!!document.getElementById("pin")');
  await accessible('on the PIN page');
  await sleep(3500);
  check('the PIN page keeps waiting while a PIN is needed', await js('location.pathname') === '/login' && probed);
  locked = false;
  check('and opens the stream by itself once it is not', await until('location.pathname==="/"&&!location.search.includes("pin")', 8000));
  same('no script errors', thrown, []);
} catch (e) {
  check('the test ran to its end', false, String(e.stack || e));
}
clearTimeout(watchdog);
const closed = new Promise(r => browser.on('exit', r));
browser.kill();
await closed;
rmSync(profile, {recursive: true, force: true, maxRetries: 5});
console.log(failures ? failures + ' check(s) failed' : 'All page checks passed');
process.exit(failures ? 1 : 0);
