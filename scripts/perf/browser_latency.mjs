// Milliseconds from the phone's screen changing to the change drawn in the viewer page, in a real
// browser: what someone watching sees, less only their monitor's own delay.
//
//   node scripts/perf/browser_latency.mjs PORT [TRIES] [--h264]
//
// Miroir must be streaming on 127.0.0.1:PORT (an adb port forward) with a still screen. The change
// is Android's pointer location overlay, a bar along the top, turned on and off through a shell
// kept open. The page samples the top of the picture on every frame it draws.
// Prints JSON: the median and every try (perf_test.py keeps the median of the best quarter), for the codec the phone is sending and, for H.264, both
// ways the page plays it: WebCodecs (HTTPS, or this computer) and the media element (plain HTTP).
import {spawn} from 'node:child_process';
import {openChrome, sleep} from '../media/chrome.mjs';

const port = +process.argv[2], tries = +(process.argv[3] || 20);
const now = () => performance.timeOrigin + performance.now();

// The shell that changes the screen: returns when the setting is written, as seen from here
const sh = spawn('adb', ['shell'], {stdio: ['pipe', 'pipe', 'ignore']});
let out = '', n = 0, on = false;
sh.stdout.setEncoding('utf8').on('data', d => { out += d; });
async function change() {
  on = !on; n++;
  sh.stdin.write(`settings put system pointer_location ${on ? 1 : 0}; echo done${n}\n`);
  while (!out.includes(`done${n}`)) await sleep(1);
  return now();
}

// Watches the picture: the mean brightness of the band where the overlay's bar appears, at each
// frame the page draws, with the time it was drawn
const WATCH = `(()=>{const c=document.createElement('canvas');c.width=64;c.height=8;const g=c.getContext('2d',{willReadFrequently:true});
window.__seen=[];const pick=()=>[document.getElementById('h264raw'),document.getElementById('h264'),document.getElementById('mjpeg')]
.find(e=>e&&getComputedStyle(e).display!=='none'&&(e.naturalWidth||e.videoWidth||e.width>300));
(function tick(){const e=pick();if(e){const w=e.naturalWidth||e.videoWidth||e.width,h=e.naturalHeight||e.videoHeight||e.height;
try{g.drawImage(e,0,h*0.045,w,h*0.025,0,0,64,8);const d=g.getImageData(0,0,64,8).data;let s=0;for(let i=0;i<d.length;i+=4)s+=d[i]+d[i+1]+d[i+2];
const v=s/(d.length/4*3),t=performance.timeOrigin+performance.now(),l=__seen[__seen.length-1];if(!l||Math.abs(l[1]-v)>0.5)__seen.push([t,v]);}catch(x){}}
requestAnimationFrame(tick);})();})()`;

async function measure(browser, label, webcodecs) {
  // Without WebCodecs the page plays H.264 through the media element, as over plain HTTP on a network
  const tab = await browser.open(`http://127.0.0.1:${port}/`, 720, 1280, 1, webcodecs ? '' : 'delete window.VideoDecoder;');
  await sleep(1000);
  await tab.until(`(()=>{const v=document.getElementById('veil');return !v||v.hidden})()`, 30000);
  await tab.js(WATCH);
  const times = [];
  for (let i = 0; i < tries; i++) {
    // Quiet first: no change in the band for a second and a half
    for (let k = 0; k < 40; k++) {
      await sleep(250);
      const last = await tab.js('(__seen[__seen.length-1]||[0])[0]');
      if (now() - last > 1500) break;
    }
    const base = await tab.js('(__seen[__seen.length-1]||[0,0])[1]');
    const t = await change();
    for (let k = 0; k < 60; k++) {
      await sleep(50);
      const hit = await tab.js(`(__seen.find(s=>s[0]>${t}&&Math.abs(s[1]-${base})>4)||[0])[0]`);
      if (hit) { times.push(Math.round(hit - t)); break; }
    }
  }
  await tab.close();
  const sorted = [...times].sort((a, b) => a - b);
  return {[label]: {median: sorted.length ? sorted[sorted.length >> 1] : null, tries: times}};
}

const browser = await openChrome();
let result = {};
try {
  result = await measure(browser, 'page', true);
  // H.264 also through the media element, as over plain HTTP on a network
  if (process.argv.includes('--h264')) Object.assign(result, await measure(browser, 'page_mse', false));
} finally {
  sh.stdin.end('settings put system pointer_location 0; exit\n');
  await browser.close();
}
console.log(JSON.stringify(result));
