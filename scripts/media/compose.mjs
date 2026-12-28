// Turns the raw screenshots into everything that's published:
//
//   build/media/repo   banners and store screenshots, laid out like the repository: copy over it to refresh.
//                      Each picture that hasn't really changed is the one the repository already has, so only
//                      real changes get committed
//   build/site         the website, with this version's number, changelog and pictures, and the
//                      performance page from CI's measurements (PERF_HISTORY, or the perf-history branch)
//
//   node scripts/media/compose.mjs [raw screenshots, build/media/raw by default]
import {appendFileSync, copyFileSync, cpSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {openChrome} from './chrome.mjs';
import {build} from './site-perf.mjs';
import {execFileSync} from 'node:child_process';

const root = fileURLToPath(new URL('../../', import.meta.url));
const raw = resolve(process.argv[2] || root + 'build/media/raw');
const repo = root + 'build/media/repo', site = root + 'build/site';
for (const dir of [repo, site]) rmSync(dir, {recursive: true, force: true});
const IMAGES = 'fastlane/metadata/android/en-US/images', store = `${repo}/${IMAGES}`;
mkdirSync(store + '/phoneScreenshots', {recursive: true});
mkdirSync(repo + '/graphics', {recursive: true});
mkdirSync(repo + '/app/src/full/res/drawable-xhdpi', {recursive: true});
cpSync(root + 'site', site, {recursive: true});
mkdirSync(site + '/media');
copyFileSync(root + 'graphics/icon.svg', site + '/icon.svg');

// Phone-shaped only, the viewer page too: the landscape ones looked odd among them on the store page
const STORE = ['app-live', 'viewer-phone', 'app-home', 'app-settings', 'app-picture', 'app-access', 'app-control', 'app-dark', 'app-camera'];
// The store's TV screenshots, taken on an Android TV emulator by capture-tv.mjs
const TV = ['tv-live', 'tv-home', 'tv-settings'];
// Named for what they show, numbered so stores that sort by name (F-Droid) keep this order
const numbered = (list, name) => `${String(list.indexOf(name) + 1).padStart(2, '0')}-${name}.png`;
const shotPath = name => TV.includes(name) ? `${IMAGES}/tvScreenshots/${numbered(TV, name)}`
  : `${IMAGES}/phoneScreenshots/${numbered(STORE, name)}`;
mkdirSync(store + '/tvScreenshots');
for (const name of [...STORE, ...TV]) copyFileSync(`${raw}/${name}.png`, repo + '/' + shotPath(name));
// The README's picture of remote control, no longer in the store
copyFileSync(`${raw}/viewer-control.png`, repo + '/graphics/viewer-control.png');

const browser = await openChrome();
try {
  const ready = '[...document.images].every(i=>i.complete&&i.naturalWidth)&&document.fonts.status==="loaded"';
  const banner = async (kind, width, height, scale, file) => {
    const url = new URL('banner.html', import.meta.url);
    url.search = new URLSearchParams({kind, raw: pathToFileURL(raw).href});
    const tab = await browser.open(url.href, width, height, scale);
    await tab.until('document.images.length===3&&' + ready);
    await tab.save(file);
    await tab.close();
  };
  // The site's pictures, scaled down and compressed
  const picture = async (name, width, height) => {
    const tab = await browser.open(pathToFileURL(`${raw}/${name}.png`).href, width, height);
    await tab.until('document.images.length===1&&' + ready);
    await tab.js(`document.body.style.cssText="margin:0;display:block";document.images[0].style.cssText="display:block;margin:0;width:${width}px;height:${height}px";1`);
    await tab.save(`${site}/media/${name}.webp`);
    await tab.close();
  };
  await Promise.all([
    banner('hero', 1200, 650, 2, repo + '/graphics/hero.png'),
    banner('social', 1280, 640, 1, repo + '/graphics/social-preview.png'),
    banner('feature', 1024, 500, 1, store + '/featureGraphic.png'),
    banner('tv', 320, 180, 2, repo + '/app/src/full/res/drawable-xhdpi/tv_banner.png'),
    picture('viewer', 1920, 1200), picture('viewer-control', 1600, 1000), picture('viewer-camera', 1600, 1000), picture('phone-lake', 1200, 540),
    picture('tv-live', 1600, 900), picture('tv-settings', 1600, 900), picture('viewer-tv', 1600, 1000),
    ...['app-home', 'app-live', 'app-settings', 'app-picture', 'app-access', 'app-control', 'app-dark', 'app-camera'].map(n => picture(n, 720, 1600)),
  ]);

  // The share of pixels that differ clearly, leaving out Android's own bars at the top and bottom of the phone
  const compare = await browser.open('about:blank', 100, 100);
  const difference = async path => {
    if (!existsSync(root + path)) return 1;
    const [before, after] = [root + path, repo + '/' + path].map(f => 'data:image/png;base64,' + readFileSync(f, 'base64'));
    return compare.js(`(async()=>{
      const [a,b]=await Promise.all(${JSON.stringify([before, after])}.map(async src=>{
        const i=new Image();i.src=src;await i.decode();
        const c=new OffscreenCanvas(i.naturalWidth,i.naturalHeight),g=c.getContext("2d");g.drawImage(i,0,0);
        return g.getImageData(0,0,c.width,c.height);}));
      if(a.width!==b.width||a.height!==b.height)return 1;
      const phone=a.height>a.width,start=phone?a.width*Math.ceil(a.height*.04)*4:0,end=a.width*(phone?Math.floor(a.height*.97):a.height)*4;let n=0;
      for(let p=start;p<end;p+=4)if(Math.max(Math.abs(a.data[p]-b.data[p]),Math.abs(a.data[p+1]-b.data[p+1]),Math.abs(a.data[p+2]-b.data[p+2]))>40)n++;
      return n/((end-start)/4);})()`);
  };
  // The frame rate and delay are never the same twice, and the stream's picture moves
  const live = ['graphics/hero.png', 'graphics/social-preview.png', `${IMAGES}/featureGraphic.png`, 'graphics/viewer-control.png', shotPath('viewer-phone')];
  const changed = [], kept = [];
  for (const path of [...live, ...[...STORE, ...TV].map(shotPath)]) {
    const d = await difference(path);
    console.log(`     ${(d * 100).toFixed(3)}% of ${path} changed`);
    if (d > (live.includes(path) ? .01 : .00002)) changed.push(path);
    else kept.push(path);
  }
  // Saved again, the same picture still comes out a little different
  for (const path of kept) copyFileSync(root + path, repo + '/' + path);
  console.log(changed.length ? 'The repository needs new pictures: ' + changed.join(', ') : 'The repository has these pictures already');
  if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `changed=${changed.length > 0}\n`);
} finally { await browser.close(); }
copyFileSync(repo + '/graphics/social-preview.png', site + '/media/social.png');

// The site names the newest release, not the version being worked on, and what that one changed.
// latest.js keeps it right between two builds of the site.
const git = (...args) => execFileSync('git', ['-C', root, ...args], {encoding: 'utf8'}).trim();
const tag = git('tag', '--list', 'v*', '--sort=-v:refname').split('\n')[0];
const at = path => tag ? git('show', `${tag}:${path}`) : readFileSync(root + path, 'utf8');
const gradle = at('app/build.gradle');
const code = gradle.match(/versionCode =? *(\d+)/)[1], version = gradle.match(/versionName =? *"([^"]+)"/)[1];
const escape = s => s.replace(/[&<>]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;'}[c]));
const changes = at(`fastlane/metadata/android/en-US/changelogs/${code}.txt`).trim().split('\n')
  .map(line => line.replace(/^•\s*/, '').trim()).filter(Boolean).map(line => `<li>${escape(line)}</li>`).join('\n');
// The measurements CI keeps on the perf-history branch, and the comparison with the others
const historyText = (() => {
  if (process.env.PERF_HISTORY) return readFileSync(process.env.PERF_HISTORY, 'utf8');
  try { return git('show', 'origin/perf-history:history.jsonl'); } catch { return ''; }
})();
const history = historyText.split('\n').filter(Boolean).map(line => JSON.parse(line));
const numbers = build(history, JSON.parse(readFileSync(root + 'site/compare.json', 'utf8')));
console.log(`Measurements: ${history.length} runs`);
rmSync(site + '/compare.json');
// What CI proved about each box of the module map, for its marks: the last ten commits of main,
// newest first, each box merged over CI, Apps and macOS (passed only if all passed)
{
  let text = '';
  if (process.env.CI_MARKS) text = readFileSync(process.env.CI_MARKS, 'utf8');
  else try { text = git('show', 'origin/perf-history:ci.jsonl'); } catch { /* none yet */ }
  const lines = text.split('\n').filter(Boolean).map(line => JSON.parse(line));
  const bySha = new Map();
  for (const l of lines) {
    const run = bySha.get(l.sha) || {sha: l.sha, date: l.date, marks: {}};
    if (l.date > run.date) run.date = l.date;
    for (const [k, m] of Object.entries(l.marks)) {
      const had = run.marks[k];
      run.marks[k] = !had ? m : had.ok && !m.ok ? m : !had.ok ? had : {...had, d: had.d + '; ' + m.d};
    }
    bySha.set(l.sha, run);
  }
  const runs = [...bySha.values()].sort((a, b) => b.date.localeCompare(a.date)).slice(0, 10);
  const keys = [...new Set(runs.flatMap(r => Object.keys(r.marks)))];
  const marks = Object.fromEntries(keys.map(k => [k, runs.map(r => r.marks[k] || null)]));
  writeFileSync(site + '/ci.json', JSON.stringify({runs: runs.map(({sha, date}) => ({sha, date})), marks}));
  console.log(`CI marks: ${runs.length} commits, ${keys.length} boxes`);
}
const fill = (text, extra = {}) => Object.entries({...numbers, ...extra}).reduce((t, [k, v]) => t.replaceAll(`{{${k}}}`, v), text);
const page = fill(readFileSync(site + '/index.html', 'utf8'), {VERSION: version, CHANGES: changes});
if (page.includes('{{')) throw new Error('index.html has a placeholder nothing fills in');
writeFileSync(site + '/index.html', page);
const perf = fill(readFileSync(site + '/performance.html', 'utf8'));
if (perf.includes('{{')) throw new Error('performance.html has a placeholder nothing fills in: ' + perf.match(/\{\{\w+\}\}/)[0]);
writeFileSync(site + '/performance.html', perf);
// The files at the root that carry a date or the version
const today = new Date().toISOString().slice(0, 10);
const expires = new Date(Date.now() + 365 * 864e5).toISOString().replace(/\.\d+Z$/, 'Z');
for (const file of ['llms.txt', 'sitemap.xml', '.well-known/security.txt']) {
  const text = readFileSync(`${site}/${file}`, 'utf8').replaceAll('{{VERSION}}', version).replaceAll('{{DATE}}', today).replaceAll('{{EXPIRES}}', expires);
  if (text.includes('{{')) throw new Error(`${file} has a placeholder nothing fills in`);
  writeFileSync(`${site}/${file}`, text);
}
// A picture the page asks for and nothing made would show as a broken image
const missing = [...page.matchAll(/src="(media\/[^"]+)"/g)].map(m => m[1]).filter(f => !existsSync(`${site}/${f}`));
if (missing.length) throw new Error('index.html shows pictures nothing made: ' + missing.join(', '));
console.log(`Miroir ${version}: ${site}/index.html`);
