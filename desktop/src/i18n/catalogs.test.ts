import { describe, expect, it } from 'vitest';
import { en, type MessageValue } from './messages/en';
import zhHant from './locales/zh-Hant';
import ja from './locales/ja';
import ko from './locales/ko';

const catalogs = { 'zh-Hant': zhHant, ja, ko } as const;
const placeholders = (value: string) =>
  [...new Set([...value.matchAll(/\{([A-Za-z_][A-Za-z0-9_]*)\}/g)].map((m) => m[1]))]
    .sort()
    .join(',');
const forms = (value: MessageValue | undefined): string[] =>
  typeof value === 'string' ? [value] : value ? Object.values(value) : [];

describe('i18n catalogs', () => {
  it('keeps identical key sets across all catalogs', () => {
    const enKeys = Object.keys(en).sort();
    for (const [locale, catalog] of Object.entries(catalogs)) {
      expect(Object.keys(catalog).sort(), `${locale} keys`).toEqual(enKeys);
    }
  });

  it('keeps placeholders and plural forms consistent', () => {
    for (const [key, value] of Object.entries(en)) {
      const expected = placeholders(key);
      for (const form of forms(value)) {
        expect(form.trim().length, `en ${key}`).toBeGreaterThan(0);
        expect(placeholders(form), `en ${key}`).toBe(expected);
      }
      for (const [locale, catalog] of Object.entries(catalogs)) {
        const translated = (catalog as Record<string, MessageValue | undefined>)[key];
        expect(translated, `${locale} missing ${key}`).toBeDefined();
        for (const form of forms(translated)) {
          expect(form.trim().length, `${locale} ${key}`).toBeGreaterThan(0);
          expect(placeholders(form), `${locale} ${key}`).toBe(expected);
        }
      }
    }
  });
});
