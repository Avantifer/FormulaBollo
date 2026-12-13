import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

function templates(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap(entry => {
    const path = join(directory, entry.name);
    return entry.isDirectory() ? templates(path) : path.endsWith('.html') ? [path] : [];
  });
}

test('decorative PrimeIcons are hidden from assistive technology in every template', () => {
  const missing = templates('src').flatMap(path => {
    const source = readFileSync(path, 'utf8');
    const tags = source.match(/<(?:i|span)\b(?:[^>"']|"[^"]*"|'[^']*')*>/g) ?? [];
    return tags.filter(tag => /\bpi(?:\s|[-"'])|\[class\]="[^"]*\.icon"/.test(tag)
      && !tag.includes('aria-hidden="true"')).map(tag => `${path}: ${tag}`);
  });
  assert.deepEqual(missing, []);
});
