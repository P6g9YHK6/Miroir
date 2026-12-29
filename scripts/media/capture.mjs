// Takes the screenshots used by the README, the store listing and the site: the app on an emulator,
// and the viewer page in Chrome while that emulator really streams to it.
//
//   node scripts/media/capture.mjs app-full-release.apk [output directory, build/media/raw by default]
//   ONLY=viewer node scripts/media/capture.mjs ...     just one part: app, viewer or dark
//
// It wipes Miroir's settings, so it only runs on an emulator, one with root (a google_apis image).
// With several devices connected, set ANDROID_SERIAL.
import {execFileSync} from 'node:child_process';
import {mkdirSync, readFileSync, writeFileSync} from 'node:fs';
import {createServer} from 'node:http';
import {openChrome, sleep} from './chrome.mjs';

const [apk, out = 'build/media/raw'] = process.argv.slice(2);
if (!apk) { console.error('usage: capture.mjs <signed release apk> [output directory]'); process.exit(2); }
const PKG = 'com.miroir', PIN = '284617', LOCAL = 18090, SCENE = 18091;
const wants = part => !process.env.ONLY || process.env.ONLY === part;
const here = path => new URL(path, import.meta.url);

const adb = (...args) => execFileSync('adb', args, {maxBuffer: 1 << 28, timeout: 60000, stdio: ['pipe', 'pipe', 'pipe']});
const shell = command => adb('shell', command).toString().trim();
if (shell('getprop ro.kernel.qemu') !== '1' && shell('getprop ro.boot.qemu') !== '1')
  throw new Error('this is not an emulator, and it would lose its Miroir settings');

mkdirSync(out, {recursive: true});
// Turns the emulator's device overlay off; true if it was on
const plain = () => {
  const on = shell('cmd overlay list').match(/\[x\] com\.android\.(internal|systemui)\.emulation\.\S+/g) ?? [];
  for (const o of on) shell('cmd overlay disable ' + o.slice(4));
  if (on.length) execFileSync('sleep', ['2']);
  return on.length > 0;
};
const booted = Date.now();

const shot = name => {
  plain();
  // Not over a system dialog
  for (let i = 0; i < 5; i++) {
    try { shell('rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml'); } catch { /* still moving */ }
    if (!waitPast(shell('cat /sdcard/ui.xml 2>/dev/null || true').match(/<node[^>]*>/g) ?? [])) break;
    execFileSync('sleep', ['1']);
  }
  writeFileSync(`${out}/${name}.png`, adb('exec-out', 'screencap', '-p')); console.log(`     ${out}/${name}.png`);
};

// Where a view is on the screen, or null: by its id in the app, and the text in it if there are several
function find(id, text = '') {
  // A failed dump must not leave an older screen to be read
  try { shell('rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml'); } catch { /* the screen was still moving */ }
  const nodes = shell('cat /sdcard/ui.xml 2>/dev/null || true').match(/<node[^>]*>/g) ?? [];
  if (waitPast(nodes)) return null;
  const node = nodes.find(n => n.includes(`resource-id="${PKG}:id/${id}"`) && n.match(/ text="([^"]*)"/)[1].includes(text));
  return node ? node.match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/).slice(1).map(Number) : null;
}
// A slow emulator can say an app isn't responding, over whatever is on screen: wait for it
function waitPast(nodes) {
  const wait = nodes.find(n => n.includes('resource-id="android:id/aerr_wait"'));
  if (!wait) return false;
  const [x1, y1, x2, y2] = wait.match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/).slice(1).map(Number);
  shell(`input tap ${(x1 + x2) >> 1} ${(y1 + y2) >> 1}`);
  console.log('     (an app was not responding, waited for it)');
  return true;
}
const accessibility = () => shell(`settings put secure enabled_accessibility_services ${PKG}/com.miroir.AccessibilityInput; settings put secure accessibility_enabled 1`);
// A busy emulator can take a while to get somewhere
async function until(what, check, ms = 30000) {
  for (const end = Date.now() + ms; Date.now() < end; await sleep(500)) if (check()) return;
  throw new Error('gave up waiting for ' + what);
}
async function waitFor(id, text) {
  for (const end = Date.now() + 30000; Date.now() < end; await sleep(500)) {
    const b = find(id, text);
    if (b) return b;
  }
  throw new Error(id + " isn't on screen");
}
async function tap(id, text) {
  const b = await waitFor(id, text);
  shell(`input tap ${(b[0] + b[2]) >> 1} ${(b[1] + b[3]) >> 1}`);
  await sleep(700);
}
// Shows the stream's name instead of the emulator's made-up address
// For a row further down a list: scrolls until it shows
async function tapFurther(id) {
  for (let i = 0; i < 4 && !find(id); i++) { shell('input swipe 540 1800 540 900 300'); await sleep(800); }
  await tap(id);
}
async function pickLocalName() {
  await tap('btn_ip_dropdown');
  await tap('tv_ip_url', 'miroir');
}
// No sound: an emulator may have no way to record it, and the error would cover the screen
async function settings(theme, control = 'REQUEST', camera = 0) {
  shell(`am force-stop ${PKG}`);
  const xml = `<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="theme">${theme}</string><string name="auth_mode">PIN</string><string name="pin">${PIN}</string>
<string name="control">${control}</string><int name="quality" value="95" />
<int name="max_width" value="1920" /><int name="max_height" value="1080" />
<boolean name="audio_enabled" value="false" /><int name="camera_mode" value="${camera}" /></map>`;
  const dir = `/data/data/${PKG}/shared_prefs`;
  const owner = shell(`stat -c %u:%g /data/data/${PKG}`);
  execFileSync('adb', ['shell', `mkdir -p ${dir} && cat > ${dir}/miroir_settings.xml && chown -R ${owner} ${dir} && restorecon -R ${dir} 2>/dev/null`], {input: xml, stdio: ['pipe', 'ignore', 'inherit']});
}
async function start(action = '') {
  shell(`am start -W -n ${PKG}/.MainActivity ${action}`);
  await sleep(1500);
}
async function stream(theme, control, camera) {
  await settings(theme, control, camera);
  await start('-a com.miroir.START_STREAM');
  // Not earlier: stopping an app also turns its accessibility service off
  accessibility();
  for (let i = 0; i < 60; i++) {
    const ok = await fetch(`http://127.0.0.1:${LOCAL}/ping?pin=${PIN}`, {signal: AbortSignal.timeout(2000)}).then(r => r.ok, () => false);
    if (ok) return sleep(1500);
    await sleep(500);
  }
  throw new Error('the stream did not start');
}

// ---- The phone ----

// adb drops the connection for a moment when it changes to root, and also just after the emulator starts
for (let i = 0; ; i++) {
  try { adb('root'); adb('wait-for-device'); if (shell('id -u') === '0') break; } catch { /* not back yet */ }
  if (i > 20) throw new Error('no root on this emulator, use a google_apis image');
  await sleep(1000);
}
adb('install', '-r', '-g', apk);
shell(`pm clear ${PKG}`);
shell(`pm grant ${PKG} android.permission.RECORD_AUDIO; pm grant ${PKG} android.permission.POST_NOTIFICATIONS; appops set ${PKG} PROJECT_MEDIA allow`);
shell('settings put system accelerometer_rotation 0; wm user-rotation lock 0; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard');
// Wi-Fi connects a while after the emulator starts, and would add its own icon to the tidy status bar
await until('Wi-Fi', () => shell('cmd wifi status').includes('Wifi is connected'));
await sleep(3000);
// Noon, full battery and no notifications, whatever the emulator is up to
// The emulator applies its pixel_7 overlay (a hole punch and a taller status bar) some time after boot,
// before or during the shots depending on the run: they moved by about 100 px. Never, then
await until('the pixel_7 overlay', () => plain() || Date.now() - booted > 30000, 40000);
shell('settings put global sysui_demo_allowed 1; settings put secure immersive_mode_confirmations confirmed; settings put global hide_error_dialogs 1');
for (const c of ['enter', 'clock -e hhmm 1200', 'battery -e level 100 -e plugged false', 'network -e wifi show -e level 4 -e fully true', 'network -e mobile hide', 'notifications -e visible false'])
  shell('am broadcast -a com.android.systemui.demo -e command ' + c);
adb('forward', `tcp:${LOCAL}`, 'tcp:8080');

// What the phone shows while it streams: a full-screen picture in its browser, without Chrome's welcome
const scene = createServer((req, res) => {
  const lake = req.url === '/lake.svg';
  res.writeHead(200, {'Content-Type': lake ? 'image/svg+xml' : 'text/html; charset=utf-8'});
  res.end(readFileSync(lake ? here('../../site/lake.svg') : here('demo.html')));
}).listen(SCENE, '127.0.0.1');
adb('reverse', `tcp:${SCENE}`, `tcp:${SCENE}`);
shell("echo '_ --disable-fre --no-first-run --no-default-browser-check' > /data/local/tmp/chrome-command-line; am set-debug-app --persistent com.android.chrome");
shell('pm clear com.android.chrome; pm grant com.android.chrome android.permission.POST_NOTIFICATIONS');

let browser;
try {
  browser = await openChrome();
  if (wants('app')) {
    console.log('The app');
    await settings('light');
    await start();
    shot('app-home');
    await stream('light');
    const watching = await browser.open(`http://127.0.0.1:${LOCAL}/?pin=${PIN}`, 1280, 800);
    await pickLocalName();
    await waitFor('tv_viewers', '1 ');
    shot('app-live');
    // Every setting has its own page, behind the settings list
    await tap('btn_settings');
    await waitFor('header_picture');
    shot('app-settings');
    await tap('header_picture');
    await waitFor('btn_detail_back');
    await sleep(600);
    shot('app-picture');
    await tap('btn_detail_back');
    // Who can watch and remote control: on the Browsers page, under where the stream goes
    await tap('header_targets');
    await tap('row_target_browsers');
    await waitFor('caption_access');
    await sleep(600);
    shot('app-access');
    for (let i = 0; i < 6; i++) {
      const b = find('caption_control');
      if (b && b[1] < 700) break;
      shell('input swipe 540 1800 540 900 300');
      await sleep(800);
    }
    // Looking for views turns accessibility services off for a moment, and the control part says so.
    // A slow emulator may not bring it back by itself, so turn it on again now and then
    let tries = 0;
    await until('the accessibility service', () => {
      if (/Bound services:\{Service\[label=Miroir/.test(shell('dumpsys accessibility'))) return true;
      if (++tries % 10 === 0) { shell('settings put secure enabled_accessibility_services null'); accessibility(); }
      return false;
    }, 90000);
    await sleep(2000);
    shot('app-control');
    await watching.close();
  }

  if (wants('viewer')) {
    console.log('The viewer page');
    await stream('light', 'UNLIMITED');
    shell(`am start -W -a android.intent.action.VIEW -d http://localhost:${SCENE}/ com.android.chrome`);
    await sleep(4000);
    shell('input tap 540 1200');
    const viewer = `http://127.0.0.1:${LOCAL}/`;
    const login = await browser.open(viewer, 1280, 800, 2);
    await login.until('document.querySelector("input[name=pin]")');
    await login.save(`${out}/viewer-login.png`);
    await login.close();
    // Chrome explains how to leave full screen for a few seconds
    await sleep(5000);

    // The page in a phone's browser, upright like the app's own pictures: the store's second
    const phone = await browser.open(viewer + '?pin=' + PIN, 360, 800, 3, '', true);
    await phone.until('typeof live!=="undefined"&&live&&img.naturalHeight>img.naturalWidth');
    await phone.until('!toastEl.classList.contains("show")', 15000);
    await sleep(1500);
    // A touch shows the page's bar and buttons, as a viewer sees it
    await phone.js('wake();1');
    await sleep(600);
    await phone.save(`${out}/viewer-phone.png`);
    await phone.close();

    const page = await browser.open(viewer + '?pin=' + PIN, 1280, 800, 2);
    const quiet = () => page.until('!toastEl.classList.contains("show")', 15000);
    await page.until('typeof live!=="undefined"&&live&&img.naturalHeight>img.naturalWidth');
    await page.until('ctl.offered');
    await page.js('btnCtl.click()');
    await page.until('ctl.state==="on"', 5000);
    // The hint about typing over HTTP goes away by itself
    await quiet();
    await page.hover(1200, 60);
    await sleep(400);
    await page.save(`${out}/viewer-control.png`);
    await page.js('btnCtl.click()');

    shell('wm user-rotation lock 1');
    await page.until('img.naturalWidth>img.naturalHeight');
    // Turning the phone brings Chrome's hint back
    await sleep(7000);
    await quiet();
    shot('phone-lake');
    await page.hover(640, 300);
    await page.hover(660, 320);
    await sleep(500);
    await page.save(`${out}/viewer.png`);
    await page.close();
    shell('wm user-rotation lock 0');
  }

  if (wants('camera')) {
    console.log('The camera');
    shell(`pm grant ${PKG} android.permission.CAMERA`);
    // Picture with the camera as its source: the lens shows only then
    await settings('light', 'REQUEST', 1);
    await start();
    await tap('btn_settings');
    await tapFurther('header_picture');
    await waitFor('btn_detail_back');
    await sleep(600);
    shot('app-camera');
    // A spare phone as a camera, lying on its side like a security camera: the stream is the camera alone.
    // The emulated phone turns too (each rotate is a quarter turn), or the virtual room comes out sideways
    for (let i = 0; i < 3; i++) adb('emu', 'rotate');
    shell('wm user-rotation lock 1');
    await stream('light', 'NONE', 1);
    const page = await browser.open(`http://127.0.0.1:${LOCAL}/?pin=${PIN}`, 1280, 800, 2);
    await page.until('typeof live!=="undefined"&&live&&img.naturalWidth>img.naturalHeight');
    // The camera takes a moment to settle its exposure, and the page's hints go by themselves
    await sleep(4000);
    await page.until('!toastEl.classList.contains("show")', 15000);
    await page.save(`${out}/viewer-camera.png`);
    await page.close();
    adb('emu', 'rotate');
    shell('wm user-rotation lock 0');
  }

  if (wants('dark')) {
    console.log('The dark theme');
    await stream('dark');
    const watching = await browser.open(`http://127.0.0.1:${LOCAL}/?pin=${PIN}`, 1280, 800);
    await pickLocalName();
    await waitFor('tv_viewers', '1 ');
    shot('app-dark');
    await watching.close();
  }
} catch (e) {
  // What was on the screen instead
  try { shot('failed'); } catch { /* the emulator is gone */ }
  throw e;
} finally {
  if (browser) await browser.close();
  scene.close();
  shell(`am force-stop ${PKG}; am broadcast -a com.android.systemui.demo -e command exit; wm user-rotation free`);
  shell('settings delete secure enabled_accessibility_services');
}
