import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { spawn } from 'node:child_process';
import { readFile, mkdtemp, rm } from 'node:fs/promises';
import { resolve, extname, sep } from 'node:path';
import { findChrome } from './image-variants.mjs';

// Run from FormulaBollo after npm run build: node scripts/static-shell.browser.mjs.
// Uses installed Chrome and the built files; holds API requests without a backend.

const dist = resolve('dist/formula-bollo/browser');
let release = false;
const mime = { '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.woff': 'font/woff', '.ico': 'image/x-icon' };
const server = createServer(async (req, res) => {
  const path = new URL(req.url, 'http://local').pathname;
  const file = resolve(dist, '.' + path);
  if (!file.startsWith(dist + sep) && file !== dist) { res.writeHead(403).end(); return; }
  const extension = extname(file);
  try {
    const body = await readFile(extension ? file : resolve(dist, 'index.html'));
    res.writeHead(200, { 'Content-Type': mime[extension] ?? 'text/html', 'Cache-Control': 'no-store' }).end(body);
  } catch { res.writeHead(404).end(); }
});
await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
const origin = `http://127.0.0.1:${server.address().port}`;
const profileRoot = resolve('.angular');
const profile = await mkdtemp(resolve(profileRoot, 'shell-chrome-'));
const child = spawn(await findChrome(), ['--headless=new', '--no-sandbox', '--disable-gpu', '--no-first-run',
  '--disable-background-networking', '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank'],
{ windowsHide: true, stdio: ['ignore', 'ignore', 'pipe'] });
const closed = new Promise(resolve => child.once('close', resolve));
let socket;
try {
  const endpoint = await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(Error('Chrome startup timed out')), 15000);
    let output = '';
    child.stderr.on('data', data => {
      output = (output + data).slice(-8000);
      const match = output.match(/DevTools listening on (ws:\/\/[^\s]+)/);
      if (match) { clearTimeout(timer); resolve(match[1]); }
    });
    child.on('error', reject);
  });
  socket = new WebSocket(endpoint);
  await new Promise(resolve => socket.addEventListener('open', resolve, { once: true }));
  const pending = new Map();
  const pausedScripts = [];
  const pausedImages = [];
  let sessionId;
  let id = 0;
  socket.addEventListener('message', ({ data }) => {
    const message = JSON.parse(data);
    if (message.sessionId === sessionId && message.method === 'Fetch.requestPaused' && message.params.request.url.includes('/intro/')) pausedImages.push(message.params.request.url);
    if (message.sessionId === sessionId && message.method === 'Fetch.requestPaused' && message.params.request.url.endsWith('.js')) {
      if (release) cdp('Fetch.continueRequest', { requestId: message.params.requestId }).catch(error => {
        if (!/Session with given id not found|Invalid InterceptionId/.test(error.message)) throw error;
      });
      else pausedScripts.push(message.params.requestId);
    }
    const request = pending.get(message.id);
    if (request) {
      pending.delete(message.id);
      clearTimeout(request.timer);
      message.error ? request.reject(Error(message.error.message)) : request.resolve(message.result);
    }
  });
  const send = (method, params = {}, sessionId) => new Promise((resolve, reject) => {
    const requestId = ++id;
    const timer = setTimeout(() => { pending.delete(requestId); reject(Error(`Chrome timeout: ${method}`)); }, 30000);
    pending.set(requestId, { resolve, reject, timer });
    socket.send(JSON.stringify({ id: requestId, method, params, sessionId }));
  });
  const cdp = (method, params) => send(method, params, sessionId);
  const evaluate = async expression => {
    const result = await cdp('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
    if (result.exceptionDetails) throw Error(result.exceptionDetails.exception?.description ?? JSON.stringify(result.exceptionDetails));
    return result.result.value;
  };
  const until = async expression => {
    for (let attempt = 0; attempt < 150; attempt++) {
      if (await evaluate(expression)) return;
      await new Promise(resolve => setTimeout(resolve, 50));
    }
    throw Error(`Timed out: ${expression}`);
  };
  const snapshot = scope => `(() => {
    const scope = document.querySelector(${JSON.stringify(scope)});
    const nodes = [...scope.querySelectorAll('h1,h2,p')].filter(el => !el.classList.contains('sr-only'));
    return { text: nodes.map(el => el.textContent.replace(/\\s+/g,' ').trim()),
      boxes: nodes.map(el => { const r = el.getBoundingClientRect(); const css = getComputedStyle(el);
        return { x:r.x,y:r.y,width:r.width,height:r.height,fontSize:css.fontSize,fontFamily:css.fontFamily,lineHeight:css.lineHeight,color:css.color }; }),
      headingVisible: !!scope.querySelector('h1') && getComputedStyle(scope.querySelector('h1')).visibility === 'visible',
      hero: (() => { const img = scope.querySelector('.principal-image img'); if (!img) return null;
        const r = img.getBoundingClientRect(); return {src:img.src,srcset:img.srcset,sizes:img.sizes,x:r.x,y:r.y,width:r.width,height:r.height}; })(),
      dark:document.documentElement.classList.contains('dark'), canvas:getComputedStyle(document.body).backgroundColor,
      appBooted:!!document.querySelector('app-root[ng-version]') };
  })()`;
  for (const width of [412, 1440]) {
    for (const theme of ['light', 'dark']) {
      for (const route of ['home', 'drivers', 'teams', 'results', 'statistics', 'statute']) {
        release = false;
        pausedScripts.length = 0;
        pausedImages.length = 0;
        const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
        ({ sessionId } = await send('Target.attachToTarget', { targetId, flatten: true }));
        await cdp('Page.enable');
        await cdp('Network.enable');
        await cdp('Network.setCacheDisabled', { cacheDisabled: true });
        await cdp('Fetch.enable', { patterns: [{ urlPattern: '*.js' }, { urlPattern: 'https://formulabollo.es:8443/*' }, { urlPattern: 'http://localhost:8080/*' }] });
        await cdp('Emulation.setDeviceMetricsOverride', { width, height: 823, deviceScaleFactor: 1, mobile: width === 412 });
        await cdp('Page.addScriptToEvaluateOnNewDocument', { source: `localStorage.setItem('theme', '${theme}');` });
        await cdp('Page.navigate', { url: `${origin}/${route}` });
        await until(`!!document.querySelector('#startup-content h1')`);
        await evaluate('document.fonts.ready.then(() => true)');
        const before = await evaluate(snapshot('#startup-content'));
        assert.equal(before.appBooted, false, route);
        assert.equal(await evaluate(`performance.getEntriesByType('resource').filter(entry => entry.initiatorType === 'script').length`), 0, 'No JS bundle loaded before the shell');
        assert.equal(before.headingVisible, true);
        assert.equal(before.dark, theme === 'dark');
        release = true;
        await Promise.all(pausedScripts.splice(0).map(requestId => cdp('Fetch.continueRequest', { requestId })));
        await until(`!document.getElementById('startup-shell') && !!document.querySelector('app-root h1')`);
        await evaluate('document.fonts.ready.then(() => true)');
        const after = await evaluate(snapshot('app-root main'));
        assert.equal(after.headingVisible, true);
        assert.equal(after.dark, before.dark);
        assert.equal(after.canvas, before.canvas);
        assert.deepEqual(after.hero, before.hero, `${route}: hero responsive attributes`);
        for (let index = 0; index < before.text.length; index++) {
          const text = before.text[index];
          const liveIndex = after.text.indexOf(text);
          assert.ok(liveIndex >= 0, `${route}: Angular text missing: ${text}`);
          assert.deepEqual(after.boxes[liveIndex], before.boxes[index], `${width} ${theme} /${route}: ${text}`);
        }
        assert.equal(await evaluate(`document.querySelector('app-root').inert || document.querySelector('app-root').hasAttribute('aria-hidden')`), false);
        if (route === 'home') assert.equal(pausedImages.length, 1, 'Preload + shell + Angular share one hero request');
        if (route === 'home') assert.equal(await evaluate(`document.querySelectorAll('link[rel="preload"][as="image"]').length`), 1);
        console.log(`PASS ${width}px ${theme} /${route}: ${before.text.length} texts; identical boxes/styles; no bundle before shell${route === 'home' ? '; one hero request' : ''}`);
        sessionId = undefined;
        await send('Target.closeTarget', { targetId });
      }
    }
  }
  console.log('PASS: all 24 built-dist route/theme/viewport comparisons; backend requests held.');
} finally {
  release = true;
  socket?.close();
  child.kill();
  await closed;
  server.closeAllConnections();
  await new Promise(resolve => server.close(resolve));
  if (!resolve(profile).startsWith(profileRoot + sep)) throw Error('Profile outside intended workspace directory');
  await rm(profile, { recursive: true, force: true, maxRetries: 10, retryDelay: 100 });
}
