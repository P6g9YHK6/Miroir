// Plays picture and sound in one MP4 (/live.mp4) on the real viewer page, in real browsers, against
// a stand-in for the phone. The MP4s are Miroir's own, made by LiveMp4Test from real H.264, Opus
// and AAC. Checks which sound the browser picks, that the video plays, and that a click unmutes it.
//
//   node scripts/live-mp4-test.mjs <dir with live-opus.mp4 and live-aac.mp4> [safari chrome firefox]
//
// Drives each browser over WebDriver: safaridriver, chromedriver and geckodriver, as on GitHub's
// macOS machines. CHROME=/path/to/chrome picks Chrome's binary.
import {spawn} from 'node:child_process';
import {readFileSync} from 'node:fs';
import {createServer} from 'node:http';
import {join} from 'node:path';

const sleep = ms => new Promise(r => setTimeout(r, ms));
const [dir = 'app/build/live-mp4', ...asked] = process.argv.slice(2);
const browsers = asked.length ? asked : ['chrome'];
let failures = 0;
const rows = [];

const page = readFileSync(new URL('../app/src/main/assets/viewer.html', import.meta.url), 'utf8')
  .replace('{{I18N}}', 'new Proxy({},{get:function(o,k){return k;}})')
  .replace('{{PIN}}', "''").replace('{{LANGS}}', '[["en","English"]]').replace('{{LANG_CHOICE}}', "''")
  .replaceAll('{{LANG}}', 'en');
if (page.includes('{{')) throw new Error('the page has a placeholder this test does not fill in');

// ---- The MP4s, cut into what the phone sends: the init segment, then each fragment when it's due ----

function split(file) {
  const b = readFileSync(join(dir, file));
  const parts = [];
  for (let at = 0; at < b.length;) {
    const size = b.readUInt32BE(at), type = b.toString('latin1', at + 4, at + 8);
    parts.push({type, data: b.subarray(at, at + size), at});
    at += size;
  }
  const init = Buffer.concat(parts.slice(0, 2).map(p => p.data));
  const avcC = init.indexOf('avcC');
  const video = 'avc1.' + [1, 2, 3].map(i => init[avcC + 4 + i].toString(16).padStart(2, '0')).join('');
  // Each moof with its mdat, due when its first sample was recorded
  const fragments = [];
  for (let i = 2; i + 1 < parts.length; i += 2) {
    const m = parts[i].data, track = m.readUInt32BE(m.indexOf('tfhd') + 8), tfdt = m.indexOf('tfdt') + 8;
    const scale = track === 1 ? 90000 : 48000, time = Number(m.readBigUInt64BE(tfdt)) / scale;
    fragments.push({time, scale, tfdt, data: Buffer.concat([m, parts[i + 1].data])});
  }
  const start = fragments[0].time;
  for (const f of fragments) f.time -= start;
  // The fixtures last whole seconds (4): the last fragment starts just before the end
  return {init, video, fragments, length: Math.ceil(fragments[fragments.length - 1].time)};
}
const media = {opus: split('live-opus.mp4'), aac: split('live-aac.mp4')};

// ---- The phone ----

let session, hits;
function phone() {
  const server = createServer((req, res) => {
    const [path, query = ''] = req.url.split('?');
    hits.push(path + (query.includes('audio=aac') ? '?audio=aac' : ''));
    if (path === '/') { res.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'}); res.end(page); }
    else if (path === '/ping') { res.writeHead(204); res.end(); }
    else if (path === '/events') {
      res.writeHead(200, {'Content-Type': 'text/event-stream'});
      res.write('data:' + JSON.stringify(session) + '\n\n');
      const keep = setInterval(() => res.write('data:{"type":"ping"}\n\n'), 4000);
      res.on('close', () => clearInterval(keep));
    } else if (path === '/live.mp4') {
      // Opus unless asked for AAC; with PCM in the app only AAC can go in an MP4
      const aac = query.includes('audio=aac');
      const m = media[aac ? 'aac' : 'opus'];
      res.writeHead(200, {'Content-Type': 'video/mp4', 'X-Video-Codec': m.video, 'X-Audio-Codec': aac ? 'mp4a.40.2' : 'opus',
        'Access-Control-Expose-Headers': 'X-Video-Codec, X-Audio-Codec', 'Cache-Control': 'no-cache'});
      res.write(m.init);
      // Round and round, each round later on the timeline, so a browser that starts slowly still has
      // something live to play
      const t0 = Date.now();
      let i = 0, round = 0;
      const tick = setInterval(() => {
        const now = (Date.now() - t0) / 1000;
        for (;;) {
          if (i === m.fragments.length) { i = 0; round++; }
          const f = m.fragments[i], at = f.time + round * m.length;
          if (at > now) break;
          const data = Buffer.from(f.data);
          data.writeBigUInt64BE(data.readBigUInt64BE(f.tfdt) + BigInt(Math.round(round * m.length * f.scale)), f.tfdt);
          res.write(data);
          i++;
        }
      }, 20);
      res.on('close', () => clearInterval(tick));
    } else { res.writeHead(503); res.end('not in this test'); }
  });
  return new Promise(ok => server.listen(0, '127.0.0.1', () => ok(server)));
}

// ---- WebDriver ----

const DRIVERS = {
  safari: {cmd: 'safaridriver', args: port => ['-p', String(port)], caps: {browserName: 'safari'}},
  chrome: {cmd: 'chromedriver', args: port => ['--port=' + port], caps: {browserName: 'chrome', 'goog:chromeOptions': {
    args: ['--headless=new', '--autoplay-policy=no-user-gesture-required', '--no-sandbox'], ...(process.env.CHROME ? {binary: process.env.CHROME} : {})}}},
  firefox: {cmd: 'geckodriver', args: port => ['--port', String(port)], caps: {browserName: 'firefox', 'moz:firefoxOptions': {
    args: ['-headless'], prefs: {'media.autoplay.default': 0}}}},
};

async function driver(name) {
  const d = DRIVERS[name], port = 4444 + Object.keys(DRIVERS).indexOf(name);
  const proc = spawn(d.cmd, d.args(port), {stdio: 'ignore'});
  const base = `http://127.0.0.1:${port}`;
  const call = async (method, path, body) => {
    const r = await fetch(base + path, {method, headers: {'Content-Type': 'application/json'}, body: body && JSON.stringify(body)});
    const j = await r.json();
    if (!r.ok) throw new Error(method + ' ' + path + ': ' + JSON.stringify(j.value).slice(0, 300));
    return j.value;
  };
  for (let i = 0; ; i++) {
    try { await fetch(base + '/status'); break; } catch (e) { if (i > 50) throw new Error(name + ': no driver'); await sleep(200); }
  }
  const {sessionId} = await call('POST', '/session', {capabilities: {alwaysMatch: d.caps}});
  const s = '/session/' + sessionId;
  return {
    go: url => call('POST', s + '/url', {url}),
    js: script => call('POST', s + '/execute/sync', {script, args: []}),
    click: async css => {
      const el = await call('POST', s + '/element', {using: 'css selector', value: css});
      await call('POST', s + '/element/' + Object.values(el)[0] + '/click', {});
    },
    async quit() { try { await call('DELETE', s); } catch (e) {} proc.kill(); },
  };
}

const STATE = `var v=document.getElementById("h264");
  return {live:typeof liveSync==="string"?liveSync:"?",time:v.currentTime,paused:v.paused,muted:v.muted,ready:v.readyState,
    pip:!document.getElementById("btn-pip").hidden,
    opus:!!(MS&&MS.isTypeSupported('video/mp4; codecs="avc1.42c00d, opus"')),
    aac:!!(MS&&MS.isTypeSupported('video/mp4; codecs="avc1.42c00d, mp4a.40.2"')),
    playing:navigator.mediaSession?navigator.mediaSession.playbackState:null,
    player:!!(presence&&!presence.paused),held:held,shows:navigator.mediaSession&&navigator.mediaSession.metadata?navigator.mediaSession.metadata.title:null};`;

function check(name, ok, got) {
  console.log((ok ? 'ok   ' : 'FAIL ') + name + (ok ? '' : ': got ' + JSON.stringify(got)));
  if (!ok) failures++;
}

async function scenario(b, server, name, audio) {
  session = {type: 'session', id: 1, w: 320, h: 240, sw: 320, sh: 240, video: 'h264', audio, av: 'sync'};
  hits = [];
  await b.go(`http://127.0.0.1:${server.address().port}/`);
  // SLOW_START_MS stands for a browser that takes its time, past the end of the 4 s media
  await sleep(1500 + (+process.env.SLOW_START_MS || 0));
  // Browsers play sound only after a click: the page unmutes the video on the first one
  await b.click('#stxt').catch(() => b.click('body'));
  await sleep(1500);
  const a = await b.js(STATE);
  await sleep(1000);
  const z = await b.js(STATE);
  const want = audio === 'opus' && a.opus ? 'opus' : a.aac ? 'aac' : '';
  const label = `${name}, sound ${audio}`;
  rows.push(`| ${name} | ${audio} | ${a.opus ? 'yes' : 'no'} | ${a.aac ? 'yes' : 'no'} | ${z.live || 'apart'} | ${(z.time - a.time).toFixed(2)} s | ${z.muted ? 'muted' : 'sound'} | ${z.pip ? 'yes' : 'no'} |`);
  check(`${label}: picks ${want || 'playing apart'}`, z.live === want, z);
  if (!want) return;
  check(`${label}: asks the phone for it`, hits.includes(want === 'aac' ? '/live.mp4?audio=aac' : '/live.mp4'), hits);
  check(`${label}: no second player for the sound`, !hits.some(h => h === '/audio.webm' || h === '/audio'), hits);
  check(`${label}: the video plays`, !z.paused && z.time - a.time > 0.5, {a, z});
  check(`${label}: a click unmutes it`, !z.muted, z);
  check(`${label}: lock-screen controls say playing`, z.playing === 'playing' || z.playing === null, z);
  if (z.playing === null) return;
  // The page as a media player: what the media keys' Pause and Play do
  check(`${label}: the page is a media player`, z.player && z.shows === 'Miroir', z);
  await b.js('holdHere(true)');
  // Safari can take a moment to report the new state, more so on its second page in a row
  let p;
  for (let i = 0; i < 10; i++) {
    await sleep(500);
    p = await b.js(STATE);
    if (p.held && p.playing === 'paused') break;
  }
  check(`${label}: Pause holds this viewer`, p.held && p.playing === 'paused', p);
  await b.js('holdHere(false)');
  await sleep(2500);
  const q = await b.js(STATE), r = (await sleep(1000), await b.js(STATE));
  check(`${label}: Play brings it back live`, !r.held && r.playing === 'playing' && !r.paused && r.time > q.time, {q, r});
}

const server = await phone();
for (const name of browsers) {
  let b;
  try {
    b = await driver(name);
    await scenario(b, server, name, 'opus');
    await scenario(b, server, name, 'pcm');
  } catch (e) {
    check(name + ' runs', false, String(e.message || e));
  } finally {
    if (b) await b.quit();
  }
}
server.close();
console.log('\n| Browser | Sound in the app | Opus in MP4 | AAC in MP4 | Picked | Played in 1 s | After a click | Picture-in-picture |');
console.log('|---|---|---|---|---|---|---|---|');
for (const r of rows) console.log(r);
console.log(failures ? `\n${failures} failed` : '\nall passed');
process.exit(failures ? 1 : 0);
