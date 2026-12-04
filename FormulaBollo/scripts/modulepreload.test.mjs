import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const script = fileURLToPath(new URL('./modulepreload.mjs', import.meta.url));

function fixture(t, files) {
  const root = mkdtempSync(join(tmpdir(), 'modulepreload-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  for (const [name, content] of Object.entries(files)) {
    mkdirSync(dirname(join(root, name)), { recursive: true });
    writeFileSync(join(root, name), content);
  }
  return root;
}

const run = (root) => spawnSync(process.execPath, [script, root], { encoding: 'utf8' });
const page = (body) => `<html><head><base href="/app/">${body}</head><body></body></html>`;

test('preloads the complete static closure once, preserving existing links and lazy loading', (t) => {
  const root = fixture(t, {
    'index.html': page(`<link href='./shared.js' rel='modulepreload'><script src="main.js" type="module"></script><script type='module' src='polyfills.js'></script>`),
    'main.js': `import { value } from './nested/a.js'; import './shared.js';
      import('./lazy.js'); const text = "import './fake.js'";
      // import './comment.js';
      /* import './block.js'; */
      const template = \`import './template.js'\`;
      const pattern = /import '.\/regexp.js'/;
      console.log(value, text, template, pattern);`,
    'nested/a.js': `export { value } from '../shared.js'; export * from './b.js';`,
    'nested/b.js': `import '../main.js'; export const other = 1;`,
    'shared.js': 'export const value = 42;',
    'polyfills.js': `import './polyfill-dep.js';`,
    'polyfill-dep.js': '',
  });
  const first = run(root);
  assert.equal(first.status, 0, first.stderr);
  const html = readFileSync(join(root, 'index.html'), 'utf8');
  for (const dependency of ['nested/a.js', 'nested/b.js', 'polyfill-dep.js']) {
    assert.ok(html.includes(`href="${dependency}"`), dependency);
  }
  assert.equal((html.match(/rel=['"]modulepreload['"]/g) ?? []).length, 4);
  assert.ok(html.includes("<link href='./shared.js' rel='modulepreload'>"));
  assert.equal(run(root).status, 0);
  assert.equal(readFileSync(join(root, 'index.html'), 'utf8'), html);
});

for (const [name, files, error] of [
  ['missing index', {}, /index\.html/],
  ['no entry', { 'index.html': page('<script src="classic.js"></script>') }, /entry/i],
  ['missing entry', { 'index.html': page('<script type="module" src="main.js"></script>') }, /main\.js/],
  ['missing transitive chunk', {
    'index.html': page('<script type="module" src="main.js"></script>'),
    'main.js': `import './a.js';`,
    'a.js': `import './missing.js';`,
  }, /missing\.js/],
]) {
  test(`fails loudly: ${name}`, (t) => {
    const root = fixture(t, files);
    const result = run(root);
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, error);
    if (files['index.html']) {
      assert.equal(readFileSync(join(root, 'index.html'), 'utf8'), files['index.html']);
    }
  });
}

test('finds static declarations after division without treating regex contents as imports', (t) => {
  const root = fixture(t, {
    'index.html': page('<script type="module" src="main.js"></script>'),
    'main.js': `const ratio = 4 / 2; import './a.js';
      const regex = /import "fake.js"/; console.log(import.meta.url, ratio, regex);`,
    'a.js': '',
  });
  const result = run(root);
  assert.equal(result.status, 0, result.stderr);
  assert.match(readFileSync(join(root, 'index.html'), 'utf8'), /href="a\.js"/);
});
