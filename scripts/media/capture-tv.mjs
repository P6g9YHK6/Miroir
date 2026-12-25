// Takes the TV screenshots for the README, the store listing and the site: the app on an Android TV
// emulator, worked with the remote's keys, and the viewer page with the TV's remote open.
//
//   node scripts/media/capture-tv.mjs app-full-release.apk [output directory, build/media/raw by default]
//
// It wipes Miroir's settings, so it only runs on an emulator with root (an android-tv image).
// With several devices connected, set ANDROID_SERIAL.
import {execFileSync} from 'node:child_process';
import {mkdirSync, writeFileSync} from 'node:fs';
import {openChrome, sleep} from './chrome.mjs';

const [apk, out = 'build/media/raw'] = process.argv.slice(2);
if (!apk) { console.error('usage: capture-tv.mjs <signed release apk> [output directory]'); process.exit(2); }
const PKG = 'com.miroir', PIN = '284617', LOCAL = 18092;

const adb = (...args) => execFileSync('adb', args, {maxBuffer: 1 << 28, timeout: 60000, stdio: ['pipe', 'pipe', 'pipe']});
const shell = command => adb('shell', command).toString().trim();
if (shell('getprop ro.kernel.qemu') !== '1' && shell('getprop ro.boot.qemu') !== '1')
  throw new Error('this is not an emulator, and it would lose its Miroir settings');
if (!shell('pm has-feature android.software.leanback').includes('true')) throw new Error('this emulator is not a TV');

mkdirSync(out, {recursive: true});
const shot = name => { writeFileSync(`${out}/${name}.png`, adb('exec-out', 'screencap', '-p')); console.log(`     ${out}/${name}.png`); };
const nodes = () => {
  try { shell('rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml'); } catch { /* the screen was still moving */ }
  return shell('cat /sdcard/ui.xml 2>/dev/null || true').match(/<node[^>]*>/g) ?? [];
};
const focused = () => (nodes().find(n => n.includes('focused="true"'))?.match(/resource-id="[^"]*?([^/"]*)"/) ?? [])[1];
const shows = (id, text = '') => nodes().some(n => n.includes(`${PKG}:id/${id}"`) && n.includes(text));
async function until(what, check, ms = 30000) {
  for (const end = Date.now() + ms; Date.now() < end; await sleep(500)) if (await check()) return;
  throw new Error('gave up waiting for ' + what);
}
const key = async (...names) => { for (const k of names) { shell('input keyevent KEYCODE_' + k); await sleep(600); } };
// Left from anywhere on the main page ends on Start, or Stop
const toStart = () => until('Start to have the focus', async () => focused() === 'btn_toggle' || (await key('DPAD_LEFT'), false));

async function settings(control = 'REQUEST') {
  shell(`am force-stop ${PKG}`);
  // The theme left to follow the system, which is dark on a TV
  const xml = `<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="auth_mode">PIN</string><string name="pin">${PIN}</string><string name="control">${control}</string>
<int name="quality" value="95" /><boolean name="audio_enabled" value="false" /></map>`;
  const dir = `/data/data/${PKG}/shared_prefs`;
  const owner = shell(`stat -c %u:%g /data/data/${PKG}`);
  execFileSync('adb', ['shell', `mkdir -p ${dir} && cat > ${dir}/miroir_settings.xml && chown -R ${owner} ${dir} && restorecon -R ${dir} 2>/dev/null`], {input: xml, stdio: ['pipe', 'ignore', 'inherit']});
}
async function stream(control) {
  await settings(control);
  shell(`am start -W -n ${PKG}/.MainActivity -a com.miroir.START_STREAM`);
  // Not earlier: stopping an app also turns its accessibility service off
  shell(`settings put secure enabled_accessibility_services ${PKG}/com.miroir.AccessibilityInput; settings put secure accessibility_enabled 1`);
  await until('the stream', () => fetch(`http://127.0.0.1:${LOCAL}/ping?pin=${PIN}`, {signal: AbortSignal.timeout(2000)}).then(r => r.ok, () => false), 30000);
  await sleep(1500);
}

for (let i = 0; ; i++) {
  try { adb('root'); adb('wait-for-device'); if (shell('id -u') === '0') break; } catch { /* not back yet */ }
  if (i > 20) throw new Error('no root on this emulator, use an android-tv image');
  await sleep(1000);
}
adb('install', '-r', '-g', apk);
shell(`pm clear ${PKG}`);
shell(`pm grant ${PKG} android.permission.RECORD_AUDIO; appops set ${PKG} PROJECT_MEDIA allow; input keyevent KEYCODE_WAKEUP`);
shell('settings put global hide_error_dialogs 1');
adb('forward', `tcp:${LOCAL}`, 'tcp:8080');

const browser = await openChrome();
try {
  console.log('The app on a TV');
  await settings();
  shell(`am start -W -n ${PKG}/.MainActivity`);
  await until('Start to have the focus', () => focused() === 'btn_toggle');
  shot('tv-home');

  await stream();
  const watching = await browser.open(`http://127.0.0.1:${LOCAL}/?pin=${PIN}`, 1280, 800);
  await until('a viewer', () => shows('tv_viewers', '1 '));
  await toStart();
  shot('tv-live');
  await key('DPAD_UP', 'DPAD_CENTER');
  await until('the settings', () => shows('header_picture'));
  await sleep(600);
  shot('tv-settings');
  await watching.close();

  console.log('The viewer page with the TV\'s remote');
  await stream('UNLIMITED');
  // The TV's own home screen, for the stream to show
  await key('HOME');
  await sleep(3000);
  const page = await browser.open(`http://127.0.0.1:${LOCAL}/?pin=${PIN}`, 1280, 800, 2);
  await page.until('typeof live!=="undefined"&&live&&img.naturalWidth>img.naturalHeight');
  await page.until('ctl.offered');
  await page.js('btnCtl.click()');
  await page.until('ctl.state==="on"&&$("tv-wrap").offsetParent!==null', 10000);
  await page.until('!toastEl.classList.contains("show")', 15000);
  await page.js('$("btn-tv").click()');
  await page.until('$("tv").classList.contains("open")', 5000);
  // The dock stays while the pointer is over it
  await page.hover(1200, 60);
  await sleep(400);
  await page.save(`${out}/viewer-tv.png`);
  await page.close();
} catch (e) {
  try { shot('tv-failed'); } catch { /* the emulator is gone */ }
  throw e;
} finally {
  await browser.close();
  shell(`am force-stop ${PKG}`);
}
