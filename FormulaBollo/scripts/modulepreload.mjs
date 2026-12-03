import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import ts from 'typescript';

// Match emitted ESM declarations, skipping comments and literals so text that
// resembles an import cannot pull lazy chunks into the initial load.
function staticImports(source) {
  const file = ts.createSourceFile('chunk.js', source, ts.ScriptTarget.Latest, false, ts.ScriptKind.JS);
  const imports = [];
  for (const statement of file.statements) {
    if ((ts.isImportDeclaration(statement) || ts.isExportDeclaration(statement)) &&
        statement.moduleSpecifier && ts.isStringLiteral(statement.moduleSpecifier)) {
      imports.push(statement.moduleSpecifier.text);
    }
  }
  return imports;
}

function attributes(tag) {
  return Object.fromEntries([...tag.matchAll(/([\w-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/g)]
    .map(([, name, double, single, bare]) => [name.toLowerCase(), double ?? single ?? bare]));
}

function completePreloads(root) {
  const index = join(root, 'index.html');
  const html = readFileSync(index, 'utf8');
  const origin = 'https://build.invalid/';
  const baseTag = html.match(/<base\b[^>]*>/i)?.[0];
  const base = new URL(baseTag ? attributes(baseTag).href : './', origin);
  const entries = [...html.matchAll(/<script\b[^>]*>/gi)]
    .map(([tag]) => attributes(tag))
    .filter(({ type, src }) => type === 'module' && src)
    .map(({ src }) => new URL(src, base).href);
  if (!entries.length) throw new Error(`No module entry script found in ${index}`);

  const preloads = [...html.matchAll(/<link\b[^>]*>/gi)]
    .map(([tag]) => attributes(tag))
    .filter(({ rel, href }) => rel === 'modulepreload' && href)
    .map(({ href }) => new URL(href, base).href);
  const existing = new Set(preloads);
  const visited = new Set();
  function visit(href) {
    if (visited.has(href)) return;
    const url = new URL(href);
    if (url.origin !== base.origin || !url.pathname.startsWith(base.pathname)) {
      throw new Error(`Referenced chunk is outside the build directory: ${href}`);
    }
    visited.add(href);
    const filename = join(root, decodeURIComponent(url.pathname.slice(base.pathname.length)));
    const source = readFileSync(filename, 'utf8');
    for (const specifier of staticImports(source)) visit(new URL(specifier, url).href);
  }
  entries.forEach(visit);
  const dependencies = [...visited].filter((href) => !entries.includes(href));
  const missing = dependencies.filter((href) => !existing.has(href));
  if (missing.length) {
    if (!html.includes('</head>')) throw new Error(`Missing </head> in ${index}`);
    const links = missing.map((href) => {
      const url = new URL(href);
      const path = url.pathname.slice(base.pathname.length) + url.search + url.hash;
      return `<link rel="modulepreload" href="${path.replaceAll('&', '&amp;').replaceAll('"', '&quot;')}">`;
    }).join('');
    writeFileSync(index, html.replace('</head>', `${links}</head>`));
  }
  console.log(`Modulepreloads: ${preloads.length} -> ${preloads.length + missing.length}; ` +
    `all ${dependencies.length} static dependencies covered (${entries.length} entry scripts).`);
}

try {
  const defaultRoot = join(dirname(fileURLToPath(import.meta.url)), '../dist/formula-bollo/browser');
  completePreloads(resolve(process.argv[2] ?? defaultRoot));
} catch (error) {
  console.error(`Modulepreload post-build failed: ${error.message}`);
  process.exitCode = 1;
}
