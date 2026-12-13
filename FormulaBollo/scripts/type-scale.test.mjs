import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';
import Aura from '@primeuix/themes/aura';
import ts from 'typescript';
import { compile } from 'tailwindcss';

const root = new URL('../', import.meta.url);
const read = path => readFileSync(new URL(path, root), 'utf8');
const scale = [12, 14, 16, 18, 20, 24, 32];
const tokens = new Map();
for (const source of [read('node_modules/tailwindcss/theme.css'), read('src/styles.scss')]) {
  for (const [, name, value] of source.matchAll(/(--text-[\w-]+)\s*:\s*([^;]+);/g)) tokens.set(name, value.trim());
}

function pixels(value, seen = new Set()) {
  const variable = value.match(/^var\((--[\w-]+)\)$/)?.[1];
  if (variable && !seen.has(variable)) return pixels(tokens.get(variable) ?? '', new Set([...seen, variable]));
  const length = value.match(/^(\d*\.?\d+)(px|rem)$/);
  return length ? Number(length[1]) * (length[2] === 'rem' ? 16 : 1) : null;
}

const offScale = value => value !== null && value <= 32 && !scale.includes(value);
const lineAt = (source, index) => source.slice(0, index).split('\n').length;

function violations(source, path) {
  // Preserve offsets for file:line diagnostics. Relative em sizes belong to their
  // parent (including clamped display titles); canvas font objects are excluded.
  const clean = source.replace(/\/\*[\s\S]*?\*\/|<!--[\s\S]*?-->/g, comment => comment.replace(/[^\n]/g, ' '));
  const found = [];
  const check = (value, index) => {
    const size = pixels(value);
    if (offScale(size)) found.push(`${path}:${lineAt(source, index)}: ${value} (${size}px)`);
  };
  for (const match of clean.matchAll(/(?:font-size|fontSize|--text-(?![\w-]*--)[\w-]+)\s*:\s*['"]?([^;\n"'{}]+)/g)) {
    check(match[1].trim().replace(/\s*!important$/, ''), match.index);
  }
  for (const match of clean.matchAll(/\bfont\s*:\s*([^;\n{}]+)/g)) {
    // The first length in a shorthand is the size; a following /ratio is leading.
    const size = match[1].match(/var\(--text-[\w-]+\)|\d*\.?\d+(?:px|rem)\b/);
    if (size && !match[1].includes('clamp(')) check(size[0], match.index);
  }
  for (const match of clean.matchAll(/(?<![\w-])text-(?:\[([^\]]+)\]|\((?:length:)?(--[\w-]+)\)|([a-z0-9][\w-]*))/g)) {
    const value = match[1]?.replace(/^length:/, '') ?? (match[2] ? `var(${match[2]})` : tokens.get(`--text-${match[3]}`));
    if (value) check(value, match.index);
  }
  return found;
}

function sources(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap(entry => {
    const path = join(directory, entry.name);
    return entry.isDirectory() ? sources(path) : /\.(html|scss|ts)$/.test(path) && !/\.spec\.ts$/.test(path) ? [path] : [];
  });
}

test('scanner detects sizes, tokens and utilities without treating leading, layout or charts as text', () => {
  const source = `font-size: 13px;
font: 700 1.375rem/1.1 sans-serif;
<p class="md:text-[26px] text-[0.8125rem] text-(length:--text-3xl)">
fontSize: '0.65rem';
font-size: 24px; line-height: 13px; width: 13px;
font-size: clamp(13px, 2vw, 30px); font-size: 40px;
font: { size: 13 }; /* font-size: 13px; */`;
  assert.equal(violations(source, 'fixture').length, 5 + Number(offScale(pixels(tokens.get('--text-3xl')))));
  assert.ok(violations(source, 'fixture')[0].startsWith('fixture:1:'));
});

test('all source text sizes up to 32px use the approved scale', () => {
  const found = sources('src').flatMap(path => violations(read(path.replaceAll('\\', '/')), path));
  assert.equal(found.length, 0, `Off-scale font sizes:\n${found.join('\n')}`);
});

test('generated utilities preserve ratios and font-size-only inheritance', async () => {
  const theme = read('src/styles.scss').match(/@theme \{[\s\S]*?\n\}/)[0];
  const compiler = await compile(`${theme}\n@tailwind utilities;`);
  const css = compiler.build(['text-xs', 'text-3xl', 'text-(length:--text-xs)', 'text-(length:--text-2xl)']);
  for (const name of ['xs', '3xl']) {
    const body = css.match(new RegExp(`\\.text-${name}\\s*\\{([^}]+)\\}`))[1];
    assert.match(body, /line-height:\s*var\(--tw-leading,\s*var\(--text-/);
  }
  const fontOnly = [...css.matchAll(/\.text-\\\([^{}]+\{([^}]+)\}/g)];
  assert.equal(fontOnly.length, 2);
  for (const [, body] of fontOnly) {
    assert.match(body, /font-size:\s*var\(--text-/);
    assert.doesNotMatch(body, /line-height/);
  }
  assert.equal(tokens.get('--text-xs--line-height'), 'calc(1.25 / 0.8125)');
  assert.equal(tokens.get('--text-3xl--line-height'), 'calc(2.25 / 1.875)');
});

test('PrimeNG inherited font tokens and preset overrides use the same scale', () => {
  const path = 'src/app/app.config.ts';
  const source = read(path);
  const ast = ts.createSourceFile(path, source, ts.ScriptTarget.Latest, true);
  const overrides = new Map();
  function visit(node, parents = []) {
    if (ts.isPropertyAssignment(node)) {
      const name = node.name.getText(ast).replace(/['"]/g, '');
      const keys = [...parents, name];
      if (ts.isStringLiteral(node.initializer)) overrides.set(keys.join('.'), { value: node.initializer.text, index: node.getStart(ast) });
      ts.forEachChild(node.initializer, child => visit(child, keys));
    } else ts.forEachChild(node, child => visit(child, parents));
  }
  visit(ast);
  const inherited = new Map();
  function collect(object, parents = []) {
    for (const [key, value] of Object.entries(object)) {
      const keys = [...parents, key];
      if (value && typeof value === 'object') collect(value, keys);
      else inherited.set(keys.join('.'), { value, index: source.indexOf('definePreset(Aura') });
    }
  }
  collect(Aura);
  const effective = new Map([...inherited, ...overrides]);
  const aliases = new Map([...effective].map(([key, token]) => [key.replace(/^semantic\./, '').replace(/[A-Z]/g, char => `.${char.toLowerCase()}`), token.value]));
  function resolve(value, seen = new Set()) {
    const alias = typeof value === 'string' && value.match(/^\{(.+)\}$/)?.[1];
    if (alias && !seen.has(alias)) return resolve(aliases.get(alias), new Set([...seen, alias]));
    return typeof value === 'string' ? pixels(value) : null;
  }
  const found = [...effective].filter(([key, token]) => key.endsWith('.fontSize') && offScale(resolve(token.value)))
    .map(([key, token]) => `${path}:${lineAt(source, token.index)}: ${key} = ${token.value} (${resolve(token.value)}px)`);
  assert.equal(found.length, 0, `Off-scale PrimeNG sizes:\n${found.join('\n')}`);
});
