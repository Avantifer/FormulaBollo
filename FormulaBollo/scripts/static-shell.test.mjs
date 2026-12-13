import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { runInNewContext } from 'node:vm';
import test from 'node:test';
import { parseTemplate } from '@angular/compiler';

const root = new URL('../', import.meta.url);
const read = path => readFileSync(new URL(path, root), 'utf8');
const index = read('src/index.html');
const routes = { home: 'home', drivers: 'drivers', teams: 'teams', results: 'races', statistics: 'statistics', statute: 'statute' };
const normalize = text => text.replace(/\s+/g, ' ').trim();
const template = route => {
  const html = index.match(new RegExp(`<template data-shell-route="/${route}">([\\s\\S]*?)</template>`))?.[1];
  assert.ok(html, `Missing static shell for /${route}`);
  return html;
};
const inlineScript = id => {
  const source = index.match(new RegExp(`<script id="${id}">([\\s\\S]*?)</script>`))?.[1];
  assert.ok(source, `Missing ${id}`);
  return source;
};

function pathTo(nodes, name, ancestors = []) {
  for (const node of nodes) {
    if (!node.name) continue;
    const path = [...ancestors, node];
    if (node.name === name) return path;
    const found = pathTo(node.children ?? [], name, path);
    if (found) return found;
  }
}

for (const [route, component] of Object.entries(routes)) {
  test(`/${route}: heading and every containing class match the real template`, () => {
    const live = read(`src/app/components/${component}/${component}.component.html`);
    const shell = template(route);
    const headingPath = html => pathTo(parseTemplate(html, 'template.html').nodes, 'h1');
    const classes = path => path.map(node => node.attributes.find(attr => attr.name === 'class')?.value ?? '');
    assert.deepEqual(classes(headingPath(shell)), classes(headingPath(live)));
    const headingText = html => normalize(html.match(/<h1\b[^>]*>([\s\S]*?)<\/h1>/)[1]);
    const expected = route === 'statute' ? read('src/app/components/statute/statute.data.ts').match(/title: '([^']+)'/)[1] : headingText(live);
    assert.equal(headingText(shell), expected);
    assert.doesNotMatch(shell, /\{\{|@if|@for|\[routerLink\]/);
    assert.doesNotMatch(shell, /<(?:a|button|input|select|summary)\b|\btabindex=/i);
  });
}

test('checked-in shell is generated from current component templates', () => {
  const result = spawnSync(process.execPath, [fileURLToPath(new URL('scripts/static-shell.mjs', root)), '--check'], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr || result.stdout);
});

test('/home keeps the dynamic season beyond the static prefix and reserves the responsive hero height', () => {
  const live = read('src/app/components/home/home.component.html');
  const boundary = live.indexOf('\t@if');
  assert.ok(boundary > 0);
  assert.doesNotMatch(live.slice(0, boundary), /\{\{|@if|\[[\w.]+\]=/);
  assert.match(live.slice(boundary), /Temporada\s+\{\{/);
  const heroClass = html => pathTo(parseTemplate(html, 'home.html').nodes, 'h1')[0].attributes.find(attr => attr.name === 'class').value;
  assert.equal(heroClass(template('home')), heroClass(live));
  assert.match(heroClass(live), /\bh-24\b/);
  assert.match(heroClass(live), /\bmd:h-72\b/);
  assert.ok(heroClass(live).includes('lg:h-[360px]'));
  assert.doesNotMatch(template('home'), /Temporada|\{\{/);
});

test('index leaves og:url to the runtime page title strategy', () => {
  assert.doesNotMatch(index, /<meta\s+property=["']og:url["']/i);
});

test('shell and booting Angular are hidden from assistive technology', () => {
  assert.match(index, /id="startup-shell"[^>]*aria-hidden="true"[^>]*inert/);
  assert.match(index, /<app-root aria-hidden="true" inert>/);
});

test('statute includes the real preamble paragraphs that can become LCP', () => {
  const paragraphs = [...read('src/app/components/statute/statute.data.ts').split('articles: []')[0].matchAll(/^\s+'([^']+)'[,]?$/gm)].map(match => match[1]);
  assert.ok(paragraphs.length >= 5);
  for (const paragraph of paragraphs) assert.ok(template('statute').includes(paragraph), paragraph);
});

test('selects only exact public paths, reuses the hero preload and leaves no templates', () => {
  for (const path of ['/', '/home', '/drivers', '/teams', '/results', '/statistics', '/statute', '/drivers/name', '/fantasy', '/missing']) {
    let chosen;
    let removed = 0;
    const attributes = {};
    const preload = { href: 'https://images.test/hero.avif', imageSrcset: 'https://images.test/hero.webp 640w', imageSizes: 'max(100vw, 598px)' };
    const document = {
      getElementById: id => id === 'startup-content' ? { replaceChildren: content => { chosen = content; } } : preload,
      querySelector: selector => selector === '[data-shell-hero]' ? { setAttribute: (key, value) => { attributes[key] = value; } } : null,
      querySelectorAll: () => Object.keys(routes).map(route => ({
        dataset: { shellRoute: `/${route}` }, content: { cloneNode: () => route }, remove: () => { removed++; }
      }))
    };
    runInNewContext(inlineScript('startup-shell-select'), { document, location: { pathname: path } });
    const route = path === '/' ? 'home' : path.slice(1);
    assert.equal(chosen, Object.hasOwn(routes, route) ? route : undefined, path);
    assert.equal(removed, 6);
    if (route === 'home') assert.deepEqual(attributes, { sizes: preload.imageSizes, srcset: preload.imageSrcset, src: preload.href });
    else assert.deepEqual(attributes, {});
  }
});

test('theme is applied before boot, including blocked storage and unavailable matchMedia', () => {
  for (const [saved, system, expected] of [['dark', false, true], ['light', true, false], [null, true, true], ['invalid', false, false], ['throws', true, true], ['throws', 'throws', false]]) {
    let dark;
    runInNewContext(inlineScript('startup-theme'), {
      localStorage: { getItem: key => { assert.equal(key, 'theme'); if (saved === 'throws') throw Error('blocked'); return saved; } },
      window: { matchMedia: query => { assert.equal(query, '(prefers-color-scheme: dark)'); if (system === 'throws') throw Error('unavailable'); return { matches: system }; } },
      document: { documentElement: { classList: { toggle: (name, value) => { assert.equal(name, 'dark'); dark = value; } } } }
    });
    assert.equal(dark, expected);
  }
});
