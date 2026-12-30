export type UiLanguage = 'auto' | 'zh' | 'zh-Hant' | 'en' | 'ja' | 'ko';
export type ResolvedLocale = Exclude<UiLanguage, 'auto'>;

export const UI_LANGUAGES: readonly UiLanguage[] = [
  'auto',
  'zh',
  'zh-Hant',
  'en',
  'ja',
  'ko',
] as const;

export const RESOLVED_LOCALES: readonly ResolvedLocale[] = [
  'zh',
  'zh-Hant',
  'en',
  'ja',
  'ko',
] as const;

/** Native names are intentionally untranslated (aligned with Web LanguagePicker and Android). */
import type { MessageKey } from './messages/en';

export const LOCALE_NATIVE_NAMES: Record<ResolvedLocale, MessageKey> = {
  zh: '简体中文',
  'zh-Hant': '繁體中文',
  en: 'English',
  ja: '日本語',
  ko: '한국어',
};

export const FALLBACK_LOCALE: ResolvedLocale = 'en';

export function isUiLanguage(value: unknown): value is UiLanguage {
  return typeof value === 'string' && (UI_LANGUAGES as readonly string[]).includes(value);
}

/** Match a BCP-47 tag to a supported UI locale; returns null when unsupported. */
export function matchUiLanguage(tag?: string | null): ResolvedLocale | null {
  if (!tag) return null;
  const normalized = tag.trim().replace(/_/g, '-');
  if (/^zh(-|$)/i.test(normalized)) {
    if (/(Hant|TW|HK|MO|141)/i.test(normalized)) return 'zh-Hant';
    return 'zh';
  }
  if (/^en(-|$)/i.test(normalized)) return 'en';
  if (/^ja(-|$)/i.test(normalized)) return 'ja';
  if (/^ko(-|$)/i.test(normalized)) return 'ko';
  return null;
}

export function getSystemLocales(): string[] {
  if (typeof navigator === 'undefined') return [];
  return Array.isArray(navigator.languages) && navigator.languages.length > 0
    ? [...navigator.languages]
    : navigator.language
      ? [navigator.language]
      : [];
}

export function detectSystemLocale(): ResolvedLocale {
  for (const tag of getSystemLocales()) {
    const matched = matchUiLanguage(tag);
    if (matched) return matched;
  }
  return FALLBACK_LOCALE;
}

export function resolveUiLanguage(mode: UiLanguage): ResolvedLocale {
  return mode === 'auto' ? detectSystemLocale() : mode;
}

/** BCP-47 tag used by Intl APIs and document.documentElement.lang. */
export function languageTag(locale: ResolvedLocale): string {
  return locale === 'zh' ? 'zh-CN' : locale;
}
