import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtemp, mkdir, writeFile, readFile, readdir, stat, utimes, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { deflateSync } from 'node:zlib';
import test from 'node:test';
import { runInNewContext } from 'node:vm';

const script = fileURLToPath(new URL('./image-variants.mjs', import.meta.url));
const run = (root, env = process.env) => spawnSync(process.execPath, [script, ...root], { encoding: 'utf8', env, timeout: 90000 });
async function fixture(t) {
  const root = await mkdtemp(join(tmpdir(), 'image variants á-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  return root;
}
// PNG fixture built with the platform: Chrome decodes by content, not extension.
function png(width, height) {
  function chunk(type, data) {
    const body = Buffer.concat([Buffer.from(type), data]);
    let crc = 0xffffffff;
    for (const byte of body) {
      crc ^= byte;
      for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
    }
    const length = Buffer.alloc(4), checksum = Buffer.alloc(4);
    length.writeUInt32BE(data.length); checksum.writeUInt32BE((crc ^ 0xffffffff) >>> 0);
    return Buffer.concat([length, body, checksum]);
  }
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width); header.writeUInt32BE(height, 4); header[8] = 8; header[9] = 6;
  return Buffer.concat([Buffer.from('89504e470d0a1a0a', 'hex'), chunk('IHDR', header),
    chunk('IDAT', deflateSync(Buffer.alloc((width * 4 + 1) * height))), chunk('IEND', Buffer.alloc(0))]);
}
async function put(root, path, data) {
  const file = join(root, path);
  await mkdir(dirname(file), { recursive: true }); await writeFile(file, data);
  return file;
}

// Read the dimensions of the WebP that was actually written (VP8X, lossless or lossy).
function webpDimensions(bytes) {
  const kind = bytes.toString('ascii', 12, 16);
  if (kind === 'VP8X') return [bytes.readUIntLE(24, 3) + 1, bytes.readUIntLE(27, 3) + 1];
  if (kind === 'VP8L') {
    const bits = bytes.readUInt32LE(21);
    return [(bits & 0x3fff) + 1, ((bits >>> 14) & 0x3fff) + 1];
  }
  assert.equal(kind, 'VP8 ');
  return [bytes.readUInt16LE(26) & 0x3fff, bytes.readUInt16LE(28) & 0x3fff];
}

test('CLI reports missing arguments, missing folders and invalid CHROME_PATH', async t => {
  assert.notEqual(run([]).status, 0);
  assert.match(run([]).stderr, /usage|images-dir/i);
  const root = await fixture(t);
  assert.match(run([join(root, 'absent')]).stderr, /directory|ENOENT/i);
  await put(root, 'drivers/season3/A/driver.webp', png(240, 120));
  const failed = run([root], { ...process.env, CHROME_PATH: join(root, 'absent-chrome') });
  assert.notEqual(failed.status, 0); assert.match(failed.stderr, /Chrome/i);
});

test('home preload uses the same responsive selection as the priority hero and only on home routes', async () => {
  const index = await readFile(new URL('../src/index.html', import.meta.url), 'utf8');
  const preload = index.match(/<script>([\s\S]*?)<\/script>/i)[1];
  for (const hostname of ['localhost', 'formulabollo.es']) {
    for (const pathname of ['/', '/home', '/races']) {
      const links = [];
      runInNewContext(preload, {
        location: { hostname, pathname },
        document: { createElement: () => ({ setAttribute(key, value) { this[key] = value; } }),
          head: { appendChild: link => links.push(link) } },
      });
      if (pathname === '/races') { assert.equal(links.length, 0); continue; }
      const api = hostname === 'localhost' ? 'http://localhost:8080' : 'https://formulabollo.es:8443';
      assert.equal(links.length, 1);
      assert.equal(links[0].href, `${api}/intro/introImage-v4.avif`);
      assert.equal(links[0].imageSrcset, [...[640, 960, 1280, 1920]
        .map(width => `${api}/intro/introImage-v4-${width}.webp ${width}w`),
        `${api}/intro/introImage-v4.avif 2400w`].join(', '));
      assert.equal(links[0].imageSizes, 'max(100vw, 598px)');
      assert.equal(links[0].fetchpriority, 'high');
    }
  }
});

test('Chrome generates only supported sources, preserves originals, skips fresh variants and never upscales', async t => {
  const { findChrome } = await import('./image-variants.mjs');
  if (!await findChrome()) { t.skip('Google Chrome is not installed'); return; }
  const root = await fixture(t);
  const sources = {
    'drivers/season3/Peña López/driver.webp': png(240, 120),
    'teams/season3/Team Space/logo/logo.webp': png(120, 60),
    'races/São Paulo/circuit.avif': png(1000, 500),
    'intro/introImage-v4.avif': png(2400, 900),
    'drivers/default/default.webp': png(240, 120),
    'drivers/season3/A/driver-96.webp': png(240, 120),
    'drivers/season3/A/driver.png': png(240, 120),
    'teams/season3/A/car/car.webp': png(240, 120),
  };
  for (const [path, data] of Object.entries(sources)) await put(root, path, data);
  const first = run([root]);
  assert.equal(first.status, 0, first.stderr);
  assert.match(first.stdout, /generated=9/);
  assert.deepEqual((await readdir(join(root, 'intro'))).sort(), [
    'introImage-v4-1280.webp', 'introImage-v4-1920.webp', 'introImage-v4-640.webp',
    'introImage-v4-960.webp', 'introImage-v4.avif',
  ]);
  for (const [path, data] of Object.entries(sources)) assert.deepEqual(await readFile(join(root, path)), data);
  const driver = join(root, 'drivers/season3/Peña López/driver-96.webp');
  const bytes = await readFile(driver);
  assert.equal(bytes.toString('ascii', 0, 4), 'RIFF');
  assert.equal(bytes.toString('ascii', 8, 12), 'WEBP');
  for (const [source, widths, ratio] of [
    ['drivers/season3/Peña López/driver.webp', [96, 192], 0.5],
    ['teams/season3/Team Space/logo/logo.webp', [96], 0.5],
    ['races/São Paulo/circuit.avif', [640, 960], 0.5],
    ['intro/introImage-v4.avif', [640, 960, 1280, 1920], 0.375],
  ]) {
    for (const width of widths) {
      const variant = join(root, source.replace(/\.[^.]+$/, `-${width}.webp`));
      assert.deepEqual(webpDimensions(await readFile(variant)), [width, width * ratio], variant);
    }
  }
  assert.deepEqual((await readdir(join(root, 'teams/season3/Team Space/logo'))).sort(), ['logo-96.webp', 'logo.webp']);
  const before = (await stat(driver)).mtimeMs;
  const second = run([root]);
  assert.equal(second.status, 0, second.stderr); assert.match(second.stdout, /generated=0/);
  assert.equal((await stat(driver)).mtimeMs, before);
  const source = join(root, 'drivers/season3/Peña López/driver.webp');
  await utimes(driver, new Date(0), new Date(0));
  const third = run([root]);
  assert.equal(third.status, 0, third.stderr); assert.match(third.stdout, /generated=1/);
  assert.ok((await stat(driver)).mtimeMs >= (await stat(source)).mtimeMs);
  assert.equal((await readdir(dirname(driver))).some(name => name.includes('.tmp')), false);
});

test('Chrome decode failures exit non-zero without changing the source or leaving partial variants', async t => {
  const { findChrome } = await import('./image-variants.mjs');
  if (!await findChrome()) { t.skip('Google Chrome is not installed'); return; }
  const root = await fixture(t);
  const source = await put(root, 'drivers/season3/Broken/driver.webp', 'broken');
  const result = run([root]);
  assert.notEqual(result.status, 0); assert.match(result.stderr, /driver.webp|decode/i);
  assert.equal(await readFile(source, 'utf8'), 'broken');
  assert.deepEqual(await readdir(dirname(source)), ['driver.webp']);
});
