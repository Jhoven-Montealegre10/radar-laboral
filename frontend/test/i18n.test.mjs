import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { PLATFORM_LANGUAGES, platformLanguage, translate } from '../src/i18n.ts';

test('uses Spanish as the default and preserves working-language data', () => {
  assert.equal(platformLanguage(undefined).id, 'ES');
  assert.equal(translate('ES', 'Vacantes'), 'Vacantes');
  assert.equal(translate('FR', 'Java Backend at Nébula Labs'), 'Java Backend at Nébula Labs');
  assert.deepEqual(PLATFORM_LANGUAGES.map(language => language.id), ['ES', 'EN', 'PT', 'FR', 'IT']);
});

test('renders navigation in each language and interpolates dynamic values', () => {
  assert.deepEqual(PLATFORM_LANGUAGES.map(({ id }) => translate(id, 'Mis perfiles')),
    ['Mis perfiles', 'My profiles', 'Meus perfis', 'Mes profils', 'I miei profili']);
  assert.equal(translate('EN', 'Guardar {title}', { title: 'Java Lead' }), 'Save Java Lead');
  assert.equal(translate('FR', 'Revisión del {date} para el perfil activo.', { date: '20/12/2026' }),
    'Offres examinées le 20/12/2026 pour le profil actif.');
});

test('ships entries for literal translation keys and keeps every placeholder', () => {
  const template = readFileSync(new URL('../src/app.html', import.meta.url), 'utf8');
  const filters = readFileSync(new URL('../src/search-filters.ts', import.meta.url), 'utf8');
  const component = readFileSync(new URL('../src/main.ts', import.meta.url), 'utf8');
  const keys = new Set([...template.matchAll(/\bt\('([^']+)'/g),
    ...filters.matchAll(/\bt\('([^']+)'/g), ...component.matchAll(/\bthis\.t\('([^']+)'/g)].map(match => match[1]));
  const source = readFileSync(new URL('../src/i18n.ts', import.meta.url), 'utf8');
  const entries = new Map([...source.matchAll(/^  ("(?:[^"\\]|\\.)*"): (\[.*\]),$/gm)]
    .map(match => [JSON.parse(match[1]), JSON.parse(match[2])]));
  for (const key of keys) assert.ok(entries.has(key), `Missing translation for ${key}`);
  for (const [key, values] of entries) {
    assert.equal(values.length, 4);
    const placeholders = [...key.matchAll(/\{\w+\}/g)].map(match => match[0]).sort();
    for (const value of values) {
      assert.ok(value.trim());
      assert.deepEqual([...value.matchAll(/\{\w+\}/g)].map(match => match[0]).sort(), placeholders);
    }
  }
});
