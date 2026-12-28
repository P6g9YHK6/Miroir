// A headless Chrome driven over a pipe, so nothing has to be installed from npm.
import {spawn, spawnSync} from 'node:child_process';
import {mkdtempSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';

export const sleep = ms => new Promise(r => setTimeout(r, ms));

export async function openChrome() {
  const binary = process.env.CHROME || ['google-chrome', 'chromium', 'chromium-browser'].find(c => spawnSync(c, ['--version']).status === 0);
  if (!binary) throw new Error('no Chrome found, set CHROME=/path/to/chrome');
  const profile = mkdtempSync(join(tmpdir(), 'media-'));
  const browser = spawn(binary, ['--headless=new', '--no-sandbox', '--disable-gpu', '--hide-scrollbars', '--no-first-run',
    '--allow-file-access-from-files', '--remote-debugging-pipe', '--user-data-dir=' + profile, 'about:blank'],
    {stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe']});
  let last = 0, rest = '', turn = Promise.resolve();
  const waiting = {};
  browser.stdio[4].setEncoding('utf8').on('data', chunk => {
    const parts = (rest + chunk).split('\0'); rest = parts.pop();
    for (const part of parts) {
      const m = JSON.parse(part);
      if (waiting[m.id]) { waiting[m.id](m); delete waiting[m.id]; }
    }
  });
  const send = (method, params = {}, sessionId) => new Promise((ok, bad) => {
    const id = ++last;
    waiting[id] = m => m.error ? bad(new Error(method + ': ' + m.error.message)) : ok(m.result);
    browser.stdio[3].write(JSON.stringify({id, method, params, sessionId}) + '\0');
  });

  return {
    // A tab of the given size; scale 2 gives pictures for high-density screens
    // prelude: a script to run in each page before its own; phone: a phone's browser, touch and all
    async open(url, width, height, scale = 1, prelude = '', phone = false) {
      const {targetId} = await send('Target.createTarget', {url: 'about:blank'});
      const {sessionId: tab} = await send('Target.attachToTarget', {targetId, flatten: true});
      const resize = (w, h, s = scale) => send('Emulation.setDeviceMetricsOverride', {width: w, height: h, deviceScaleFactor: s, mobile: phone}, tab);
      await resize(width, height);
      await send('Page.enable', {}, tab);
      if (phone) {
        await send('Emulation.setTouchEmulationEnabled', {enabled: true, maxTouchPoints: 5}, tab);
        await send('Emulation.setUserAgentOverride', {userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36'}, tab);
      } else {
        // Headless Chrome on a server has no mouse, and the viewer page looks for one
        await send('Page.addScriptToEvaluateOnNewDocument', {source: `window.matchMedia=(function(real){return function(q){
          return q==="(pointer:fine)"?{matches:true}:real.call(window,q);};})(window.matchMedia);`}, tab);
      }
      if (prelude) await send('Page.addScriptToEvaluateOnNewDocument', {source: prelude}, tab);
      await send('Page.navigate', {url}, tab);
      const js = async expression => {
        const r = await send('Runtime.evaluate', {expression, awaitPromise: true, returnByValue: true}, tab);
        if (r.exceptionDetails) throw new Error(expression + ': ' + r.exceptionDetails.exception?.description);
        return r.result.value;
      };
      return {
        js, resize,
        async until(expression, ms = 20000) {
          for (const end = Date.now() + ms; Date.now() < end; await sleep(100)) if (await js(expression).catch(() => false)) return;
          throw new Error('gave up waiting for ' + expression);
        },
        hover: (x, y) => send('Input.dispatchMouseEvent', {type: 'mouseMoved', x, y}, tab),
        save: file => turn = turn.then(async () => {
          // Chrome may never paint a tab that isn't in front, so they take turns
          await send('Target.activateTarget', {targetId});
          const {data} = await send('Page.captureScreenshot', file.endsWith('.webp') ? {format: 'webp', quality: 86} : {format: 'png'}, tab);
          writeFileSync(file, Buffer.from(data, 'base64'));
          console.log('     ' + file);
        }),
        close: () => send('Target.closeTarget', {targetId}),
      };
    },
    async close() {
      const closed = new Promise(r => browser.on('exit', r));
      browser.kill();
      await closed;
      rmSync(profile, {recursive: true, force: true, maxRetries: 5});
    },
  };
}
