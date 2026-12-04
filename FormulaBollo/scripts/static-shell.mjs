import { readFileSync, writeFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import ts from 'typescript';

const root = new URL('../', import.meta.url);
const read = path => readFileSync(new URL(path, root), 'utf8').replaceAll('\r\n', '\n');
const component = name => read(`src/app/components/${name}/${name}.component.html`);
const escape = text => String(text).replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('"', '&quot;');

function before(source, marker) {
  const end = source.indexOf(marker);
  if (end < 0) throw new Error(`Static shell boundary missing: ${marker}`);
  return source.slice(0, end);
}

// Only static prefixes are copied; close the containers still open at the boundary.
function closeContainers(prefix) {
  if (/\{\{|@if|@for|\[[\w.]+\]=/.test(prefix)) throw new Error('Dynamic content in static shell prefix');
  const stack = [];
  for (const [, closing, tag] of prefix.matchAll(/<(\/?)([\w-]+)\b[^>]*>/g)) {
    if (closing) {
      if (stack.pop() !== tag) throw new Error(`Unbalanced static prefix: ${tag}`);
    } else if (!['img', 'br', 'hr'].includes(tag)) stack.push(tag);
  }
  return prefix + stack.reverse().map(tag => `</${tag}>`).join('');
}

function statuteShell() {
  // This local data module has no imports or side effects; transpile its typed constant.
  const exports = {};
  const data = ts.transpileModule(read('src/app/components/statute/statute.data.ts'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS }
  }).outputText;
  runInNewContext(data, { exports });
  const statute = exports.STATUTE;
  const html = component('statute');
  const titleCount = statute.sections.length;
  const articleCount = statute.sections.reduce((total, section) => total + section.articles.length, 0);
  let prefix = before(html, '\n\t\t<div class="mt-6 grid');
  prefix = prefix.replaceAll('{{ statute.title }}', escape(statute.title))
    .replaceAll('{{ statute.subtitle }}', escape(statute.subtitle))
    .replaceAll('{{ titleCount }}', String(titleCount)).replaceAll('{{ articleCount }}', String(articleCount))
    .replace(/<a\b([\s\S]*?)<\/a>/, (_, link) => '<span' + link.replace(/\s+(?:href|target|rel)="[^"]*"|\s+download/g, '') + '</span>');
  const grid = html.match(/<div class="mt-6 grid[^>]*>/)[0];
  const details = html.match(/<details class="([^"]*)">\s*<summary class="([^"]*)">([^<]*)<\/summary>/);
  const document = html.match(/<div class="statute-document[^>]*>/)[0];
  const section = html.match(/<section \[id\]="section.id"[^>]*class="([^"]*)">/)[1];
  const heading = html.match(/<h2 \[id\]="section.id \+ '-title'"[^>]*class="([^"]*)">/)[1];
  const intro = html.match(/<div class="space-y-4 p-4 text-ink-soft[^>]*>/)[0];
  const paragraph = html.match(/<p class="max-w-3xl leading-relaxed">/)[0];
  prefix += `${grid}<div class="hidden lg:block"></div><div class="${details[1]}"><div class="${details[2]}">${details[3]}</div></div>${document}`;
  prefix += `<section class="${section}"><header class="bg-pit p-4 text-on-pit sm:p-6"><h2 class="${heading}">${escape(statute.preamble.title)}</h2></header>${intro}`;
  prefix += statute.preamble.intro.map(text => `${paragraph}${escape(text)}</p>`).join('');
  prefix += '</div></section>';
  return closeContainers(prefix);
}

function renderRoutes() {
  const home = closeContainers(before(component('home'), '\t@if') +
    '<img data-shell-hero alt="" class="object-cover absolute inset-0 h-full w-full" fetchpriority="high">');
  const routes = { home };
  const seasonHeight = read('src/shared/components/select-seasons/select-seasons.component.html')
    .match(/class="flex (min-h-\[[^\]]+\])/)[1];
  for (const route of ['drivers', 'teams', 'results']) {
    let prefix = before(component(route === 'results' ? 'races' : route), '<select-seasons');
    prefix += `<div class="block ${seasonHeight} min-w-0 max-w-full md:ml-auto"></div>`;
    if (route === 'results') prefix += '</header><div class="startup-data-space rounded-panel bg-panel-alt"></div>';
    else prefix += '</div><div class="startup-data-space"></div>';
    routes[route] = closeContainers(prefix);
  }
  routes.statistics = closeContainers(before(component('statistics'), '<div class="content-tabs"') + '<div class="startup-data-space"></div>');
  routes.statute = statuteShell();
  return Object.entries(routes).map(([route, html]) => `<template data-shell-route="/${route}">\n${html.trim()}\n</template>`).join('\n');
}

const index = new URL('src/index.html', root);
const html = read('src/index.html');
const marker = /<!-- startup-routes:start -->[\s\S]*?<!-- startup-routes:end -->/;
if (!marker.test(html)) throw new Error('Static shell markers missing from index.html');
const generated = html.replace(marker, `<!-- startup-routes:start -->\n${renderRoutes()}\n<!-- startup-routes:end -->`);
if (process.argv.includes('--check')) {
  if (generated !== html) {
    console.error('Static shell is stale. Run node scripts/static-shell.mjs.');
    process.exitCode = 1;
  } else console.log('Static shell matches all six component templates.');
} else if (generated !== html) {
  writeFileSync(index, generated);
  console.log('Static shell generated from all six component templates.');
}
