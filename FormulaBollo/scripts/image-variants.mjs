import { spawn } from 'node:child_process';
import { access, mkdtemp, readdir, readFile, writeFile, rename, rm, stat } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve, delimiter } from 'node:path';
import { pathToFileURL } from 'node:url';

export async function findChrome() {
  const candidates = process.env.CHROME_PATH ? [process.env.CHROME_PATH] : [
    ...[process.env.PROGRAMFILES, process.env['PROGRAMFILES(X86)'], process.env.LOCALAPPDATA]
      .filter(Boolean).map(base => join(base, 'Google/Chrome/Application/chrome.exe')),
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
    ...(process.env.PATH ?? '').split(delimiter).flatMap(base =>
      ['google-chrome', 'google-chrome-stable'].map(name => join(base, name))),
  ];
  for (const candidate of candidates) {
    try { await access(candidate); return candidate; } catch { /* Try the next installed Chrome. */ }
  }
  return null;
}

function widthsFor(path) {
  if (/^drivers\/season\d+\/[^/]+\/driver\.webp$/.test(path) ||
      /^teams\/season\d+\/[^/]+\/logo\/logo\.webp$/.test(path)) return [96, 192];
  if (/^races\/[^/]+\/circuit\.avif$/.test(path)) return [640, 960];
  if (path === 'intro/introImage-v4.avif') return [640, 960, 1280, 1920];
  return [];
}

async function* sources(root, relative = '') {
  for (const entry of await readdir(join(root, relative), { withFileTypes: true })) {
    const path = relative ? `${relative}/${entry.name}` : entry.name;
    if (entry.isDirectory()) yield* sources(root, path);
    else if (entry.isFile() && widthsFor(path).length) yield path;
  }
}

async function chromeSession(executable) {
  const profile = await mkdtemp(join(tmpdir(), 'image-variants-chrome-'));
  const child = spawn(executable, ['--headless=new', '--no-sandbox', '--disable-gpu',
    '--disable-background-networking', '--no-first-run', '--no-default-browser-check',
    '--remote-debugging-address=127.0.0.1', '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank'],
  { windowsHide: true, stdio: ['ignore', 'ignore', 'pipe'] });
  const closed = new Promise(resolve => child.once('close', resolve));
  let socket;
  const pending = new Map();
  const failPending = error => {
    for (const request of pending.values()) request.reject(error);
    pending.clear();
  };
  async function close() {
    socket?.close();
    child.kill();
    await closed;
    await rm(profile, { recursive: true, force: true, maxRetries: 10, retryDelay: 100 });
  }
  try {
    const endpoint = await new Promise((resolve, reject) => {
      let output = '';
      const timer = setTimeout(() => reject(new Error('Chrome startup timed out')), 20000);
      const finish = (error, value) => { clearTimeout(timer); error ? reject(error) : resolve(value); };
      child.once('error', error => finish(error));
      child.once('exit', code => finish(new Error(`Chrome exited (${code}) before DevTools was ready`)));
      child.stderr.on('data', data => {
        output = (output + data).slice(-8000);
        const match = output.match(/DevTools listening on (ws:\/\/[^\s]+)/);
        if (match) finish(null, match[1]);
      });
    });
    socket = new WebSocket(endpoint);
    await new Promise((resolve, reject) => {
      socket.addEventListener('open', resolve, { once: true });
      socket.addEventListener('error', () => reject(new Error('Cannot connect to Chrome DevTools')), { once: true });
    });
    socket.addEventListener('close', () => failPending(new Error('Chrome DevTools disconnected')));
    socket.addEventListener('message', event => {
      const message = JSON.parse(event.data), request = pending.get(message.id);
      if (!request) return;
      pending.delete(message.id);
      message.error ? request.reject(new Error(message.error.message)) : request.resolve(message.result);
    });
    let id = 0;
    const send = (method, params = {}, sessionId) => new Promise((resolve, reject) => {
      const requestId = ++id;
      const timer = setTimeout(() => { pending.delete(requestId); reject(new Error(`Chrome timeout: ${method}`)); }, 30000);
      pending.set(requestId, {
        resolve: value => { clearTimeout(timer); resolve(value); },
        reject: error => { clearTimeout(timer); reject(error); },
      });
      socket.send(JSON.stringify({ id: requestId, method, params, sessionId }));
    });
    const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
    return {
      close,
      async evaluate(expression) {
        const response = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true }, sessionId);
        if (response.exceptionDetails) throw new Error(response.exceptionDetails.exception?.description ?? 'Chrome evaluation failed');
        return response.result.value;
      },
    };
  } catch (error) { await close(); throw error; }
}

export async function generate(root) {
  if (!(await stat(root)).isDirectory()) throw new Error(`Not an images directory: ${root}`);
  const files = [];
  for await (const path of sources(root)) files.push(path);
  if (!files.length) return { sources: 0, generated: 0, skipped: 0 };
  const executable = await findChrome();
  if (!executable) throw new Error('Google Chrome not found; install it separately or set CHROME_PATH to its executable');
  const chrome = await chromeSession(executable);
  const counts = { sources: files.length, generated: 0, skipped: 0 };
  try {
    for (const path of files) {
      try {
        const source = join(root, path), sourceStat = await stat(source);
        const base64 = (await readFile(source)).toString('base64');
        const dimensions = await chrome.evaluate(`(async () => {
          globalThis.sourceImage = new Image();
          sourceImage.src = 'data:application/octet-stream;base64,${base64}';
          await sourceImage.decode();
          return { width: sourceImage.naturalWidth, height: sourceImage.naturalHeight };
        })()`);
        for (const width of widthsFor(path)) {
          if (width > dimensions.width) continue;
          const output = source.replace(/\.[^.]+$/, `-${width}.webp`);
          try {
            if ((await stat(output)).mtimeMs >= sourceStat.mtimeMs) { counts.skipped++; continue; }
          } catch (error) { if (error.code !== 'ENOENT') throw error; }
          const encoded = await chrome.evaluate(`(() => {
            const canvas = document.createElement('canvas');
            canvas.width = ${width}; canvas.height = ${Math.max(1, Math.round(width * dimensions.height / dimensions.width))};
            const context = canvas.getContext('2d');
            context.imageSmoothingQuality = 'high';
            context.drawImage(sourceImage, 0, 0, canvas.width, canvas.height);
            return canvas.toDataURL('image/webp', 0.82);
          })()`);
          if (!encoded.startsWith('data:image/webp;base64,')) throw new Error('Chrome did not encode WebP');
          const temporary = `${output}.${process.pid}.tmp`;
          try {
            await writeFile(temporary, Buffer.from(encoded.split(',')[1], 'base64'), { flag: 'wx' });
            await rename(temporary, output);
          } finally { await rm(temporary, { force: true }); }
          counts.generated++;
        }
      } catch (error) { throw new Error(`${path}: ${error.message}`); }
    }
  } finally { await chrome.close(); }
  return counts;
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  try {
    if (process.argv.length !== 3) throw new Error('Usage: node scripts/image-variants.mjs <images-dir>');
    const counts = await generate(resolve(process.argv[2]));
    console.log(Object.entries(counts).map(([key, value]) => `${key}=${value}`).join(' '));
  } catch (error) {
    console.error(`image-variants: ${error.message}`);
    process.exitCode = 1;
  }
}
