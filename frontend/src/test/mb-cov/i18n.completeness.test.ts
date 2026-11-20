import { describe, expect, it } from 'vitest';

const enModules = import.meta.glob('../../i18n/locales/en/*.json', { eager: true, import: 'default' });
const ptModules = import.meta.glob('../../i18n/locales/pt-BR/*.json', { eager: true, import: 'default' });

function fileName(path: string) {
  return path.split('/').pop() ?? path;
}

function byName(modules: Record<string, unknown>) {
  return new Map(Object.entries(modules).map(([path, value]) => [fileName(path), value]));
}

function leafKeys(value: unknown, prefix = ''): Map<string, unknown> {
  const out = new Map<string, unknown>();
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    for (const [key, child] of Object.entries(value)) {
      const path = prefix ? `${prefix}.${key}` : key;
      if (child && typeof child === 'object' && !Array.isArray(child)) {
        for (const [nested, nestedValue] of leafKeys(child, path)) out.set(nested, nestedValue);
      } else {
        out.set(path, child);
      }
    }
  }
  return out;
}

describe('locale catalogs', () => {
  const en = byName(enModules);
  const pt = byName(ptModules);

  it('uses the same namespace files in English and pt-BR', () => {
    expect([...pt.keys()].sort()).toEqual([...en.keys()].sort());
    expect(en.size).toBeGreaterThan(0);
  });

  it('has the same non-empty keys in every namespace', () => {
    const missing: string[] = [];
    for (const [file, enValue] of en) {
      const ptValue = pt.get(file);
      const enKeys = leafKeys(enValue);
      const ptKeys = leafKeys(ptValue);
      for (const [key, value] of enKeys) {
        if (!ptKeys.has(key)) missing.push(`pt-BR/${file} missing ${key}`);
        if (typeof value !== 'string' || !value.trim()) missing.push(`en/${file} empty ${key}`);
      }
      for (const [key, value] of ptKeys) {
        if (!enKeys.has(key)) missing.push(`en/${file} missing ${key}`);
        if (typeof value !== 'string' || !value.trim()) missing.push(`pt-BR/${file} empty ${key}`);
      }
    }
    expect(missing).toEqual([]);
  });
});
