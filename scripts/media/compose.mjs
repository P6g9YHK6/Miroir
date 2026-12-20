// Turns the raw screenshots into everything that's published:
//
//   build/media/repo   banners and store screenshots, laid out like the repository: copy over it to refresh
//   build/site         the website, with this version's number, changelog and pictures
//
//   node scripts/media/compose.mjs [raw screenshots, build/media/raw by default]
import {copyFileSync, cpSync, mkdirSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {openChrome} from './chrome.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const raw = resolve(process.argv[2] || root + 'build/media/raw');
const repo = root + 'build/media/repo', site = root + 'build/site';
for (const dir of [repo, site]) rmSync(dir, {recursive: true, force: true});
const store = repo + '/fastlane/metadata/android/en-US/images';
mkdirSync(store + '/phoneScreenshots', {recursive: true});
mkdirSync(repo + '/graphics', {recursive: true});
cpSync(root + 'site', site, {recursive: true});
mkdirSync(site + '/media');
copyFileSync(root + 'graphics/icon.svg', site + '/icon.svg');

const STORE = ['app-live', 'viewer', 'viewer-control', 'app-picture', 'app-control', 'app-dark'];
STORE.forEach((name, i) => copyFileSync(`${raw}/${name}.png`, `${store}/phoneScreenshots/${i + 1}.png`));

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
    picture('viewer', 1920, 1200), picture('viewer-control', 1600, 1000), picture('phone-lake', 1200, 540),
    ...['app-home', 'app-live', 'app-qr', 'app-picture', 'app-control', 'app-dark'].map(n => picture(n, 720, 1600)),
  ]);
} finally { await browser.close(); }
copyFileSync(repo + '/graphics/social-preview.png', site + '/media/social.png');

// The site says which version it shows, and what that one changed
const gradle = readFileSync(root + 'app/build.gradle', 'utf8');
const code = gradle.match(/versionCode (\d+)/)[1], version = gradle.match(/versionName "([^"]+)"/)[1];
const escape = s => s.replace(/[&<>]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;'}[c]));
const changes = readFileSync(`${root}fastlane/metadata/android/en-US/changelogs/${code}.txt`, 'utf8').trim().split('\n')
  .map(line => line.replace(/^•\s*/, '').trim()).filter(Boolean).map(line => `<li>${escape(line)}</li>`).join('\n');
const page = readFileSync(site + '/index.html', 'utf8').replaceAll('{{VERSION}}', version).replace('{{CHANGES}}', changes);
if (page.includes('{{')) throw new Error('index.html has a placeholder nothing fills in');
writeFileSync(site + '/index.html', page);
console.log(`Miroir ${version}: ${site}/index.html`);
