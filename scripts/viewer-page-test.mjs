// Opens the real viewer page in headless Chrome against a stand-in for the phone, and checks what
// people do there: tooltips and keys, remote control, black bars, copying, pausing and moving.
//
//   node scripts/viewer-page-test.mjs        (CHROME=/path/to/chrome to choose the browser)
import {spawn, spawnSync} from 'node:child_process';
import {createHash} from 'node:crypto';
import {mkdtempSync, readFileSync, rmSync} from 'node:fs';
import {createServer} from 'node:http';
import {tmpdir} from 'node:os';
import {join} from 'node:path';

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

const FEATURES = ['touch', 'text', 'keys', 'back', 'home', 'recents', 'notifications', 'volume_down', 'volume_up', 'rotate', 'screen', 'power'];
let jpeg = null, got = [], control = null;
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
    else if (path === '/ping') { res.writeHead(204); res.end(); }
    else if (path === '/events') {
      res.writeHead(200, {'Content-Type': 'text/event-stream'});
      events.add(res); res.on('close', () => events.delete(res));
      res.write('data:' + JSON.stringify(session) + '\n\n');
    } else if (path === '/stream') {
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
        if (m.t === 'start') say({state: 'on', grant: 'g', features: FEATURES}); else got.push(m);
      }
    });
  });
  return new Promise(r => server.listen(0, '127.0.0.1', () => r(server)));
}

// ---- The browser ----

const chrome = process.env.CHROME || ['google-chrome', 'chromium', 'chromium-browser'].find(c => spawnSync(c, ['--version']).status === 0);
if (!chrome) throw new Error('no Chrome found');
const profile = mkdtempSync(join(tmpdir(), 'viewer-page-'));
const browser = spawn(chrome, ['--headless=new', '--no-sandbox', '--disable-gpu', '--window-size=1280,800', '--no-first-run',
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

// ---- The checks ----

const server = await phone(), other = await phone();
const watchdog = setTimeout(() => { console.log('FAIL the test took too long'); browser.kill(); process.exit(1); }, 90000);
try {
  const {targetId} = await send('Target.createTarget', {url: 'about:blank'});
  tab = (await send('Target.attachToTarget', {targetId, flatten: true})).sessionId;
  await send('Runtime.enable', {}, tab);
  // The same computer everywhere: not a Mac, where the keys differ, and one that claims to have no
  // mouse until it's used, like some browsers do
  await send('Page.enable', {}, tab);
  await send('Page.addScriptToEvaluateOnNewDocument', {source: `Object.defineProperty(navigator,"platform",{get:function(){return "Linux x86_64";}});
    window.matchMedia=(function(real){return function(q){return q==="(pointer:fine)"?{matches:false}:real.call(window,q);};})(window.matchMedia);`}, tab);
  jpeg = Buffer.from((await js('(function(){var c=document.createElement("canvas");c.width=1280;c.height=720;c.getContext("2d").fillRect(0,0,1280,720);return c.toDataURL("image/jpeg");})()')).split(',')[1], 'base64');
  await send('Page.navigate', {url: `http://phone.test:${server.address().port}/`}, tab);
  check('the picture shows', await until('typeof live!=="undefined"&&live&&img.naturalWidth===1280&&phoneRatio>0'));
  same('the page is on plain HTTP', await js('window.isSecureContext'), false);

  // Watching
  same('every button has a tooltip and a key', await tooltips(),
    {'btn-ctl': 'C', 'btn-sound': 'no key', 'btn-snap': 'S', 'btn-settings': 'O', 'btn-fs': 'F'});
  await letter('o');
  check('O opens the settings', await js('$("panel").classList.contains("open")'));
  await key('Escape', 'Escape', 27);
  check('Esc closes them', !await js('$("panel").classList.contains("open")'));
  await letter('d');
  check('D opens the diagnostics', await js('$("drawer").classList.contains("open")'));
  await letter('d');
  check('and closes them', !await js('$("drawer").classList.contains("open")'));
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
  await js('btnCtl.click()');
  same('control waits while paused', await toast(), 'why_paused');
  push({type: 'pause', on: false});
  check('and resuming shows the picture again', await until('!paused&&veil.hidden'));

  // Controlling
  await letter('c');
  check('C starts control', await until('ctl.state==="on"'));
  const keys = await tooltips();
  // The snapshot makes room for the phone's buttons
  same('every button still has a key', [Object.keys(keys).length, Object.entries(keys).filter(([id, k]) => !/^Alt\+Shift\+.$/.test(k) && id !== 'btn-sound').map(String)], [4 + 10, []]);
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

  push({type: 'moved', from: server.address().port, port: other.address().port, https: false});
  check('the page follows the phone to a new port', await until(`location.port==="${other.address().port}"&&typeof live!=="undefined"&&live`, 10000));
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
