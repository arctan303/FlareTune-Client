import { useSyncExternalStore } from 'react';
import {
  detectSystemLocale,
  FALLBACK_LOCALE,
  isUiLanguage,
  languageTag,
  resolveUiLanguage,
  type ResolvedLocale,
  type UiLanguage,
} from './locales';
import { en } from './messages/en';
import type { MessageKey, MessageValue } from './messages/en';
import { selectPluralForm } from './plural';
import { setFormatLocaleProvider } from './format';

export type { MessageKey, MessageValue } from './messages/en';
export type { ResolvedLocale, UiLanguage } from './locales';
export {
  detectSystemLocale,
  languageTag,
  LOCALE_NATIVE_NAMES,
  matchUiLanguage,
  RESOLVED_LOCALES,
  resolveUiLanguage,
  UI_LANGUAGES,
} from './locales';
export {
  compareByLocale,
  formatColon,
  formatDate,
  formatDateTime,
  formatList,
  formatNumber,
  formatRelative,
  getCollator,
} from './format';

export const STORAGE_KEY = 'flaretune.desktop.uiLanguage';

type Catalog = Partial<Record<MessageKey, MessageValue>>;

const dynamicCatalogs: Record<Exclude<ResolvedLocale, 'zh' | 'en'>, () => Promise<{ default: Catalog }>> = {
  'zh-Hant': () => import('./locales/zh-Hant'),
  ja: () => import('./locales/ja'),
  ko: () => import('./locales/ko'),
};

let currentMode: UiLanguage = readStoredMode();
let currentLocale: ResolvedLocale = resolveUiLanguage(currentMode);
/** Snapshot used by useSyncExternalStore; updated only after catalog is ready for the locale. */
let syncedLocaleSnapshot: ResolvedLocale = typeof window === 'undefined' ? currentLocale : 'en';
let catalog: Catalog = {};
let catalogError: unknown = null;
let loadGeneration = 0;
let loadPromise: Promise<void> | null = null;
let activeLoadLocale: ResolvedLocale | null = null;
let listenersAttached = false;
const listeners = new Set<() => void>();

function readStoredMode(): UiLanguage {
  if (typeof window === 'undefined') return 'auto';
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    return isUiLanguage(raw) ? raw : 'auto';
  } catch {
    return 'auto';
  }
}

function writeStoredMode(mode: UiLanguage): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(STORAGE_KEY, mode);
  } catch {
    // ignore storage errors
  }
}

function syncDomLang(locale: ResolvedLocale): void {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  root.setAttribute('lang', languageTag(locale));
  root.setAttribute('data-locale', locale);
}

function emit(): void {
  for (const listener of listeners) listener();
}

function interpolate(
  template: string,
  params?: Record<string, string | number>
): string {
  if (!params) return template;
  return template.replace(/\{(\w+)\}/g, (match, name: string) =>
    Object.prototype.hasOwnProperty.call(params, name)
      ? String(params[name])
      : match
  );
}

async function loadCatalog(locale: ResolvedLocale): Promise<void> {
  const generation = ++loadGeneration;
  catalogError = null;
  if (locale === 'zh') {
    catalog = {};
    syncedLocaleSnapshot = locale;
    syncDomLang(locale);
    emit();
    return;
  }
  if (locale === 'en') {
    catalog = en as Catalog;
    syncedLocaleSnapshot = locale;
    syncDomLang(locale);
    emit();
    return;
  }
  try {
    const loader = dynamicCatalogs[locale];
    const loaded = loader ? await loader() : { default: {} as Catalog };
    if (generation !== loadGeneration) return;
    catalog = loaded.default;
  } catch (error) {
    if (generation !== loadGeneration) return;
    catalogError = error;
    catalog = en as Catalog;
    console.error('[i18n] failed to load catalog, falling back to English', error);
  }
  syncedLocaleSnapshot = locale;
  syncDomLang(locale);
  emit();
}

export function subscribeLanguage(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function getCatalogError(): unknown {
  return catalogError;
}

export function getUiLanguage(): UiLanguage {
  return currentMode;
}

export function getLocale(): ResolvedLocale {
  return syncedLocaleSnapshot;
}

function stripKeyContext(key: string): string {
  const idx = key.indexOf('::');
  return idx >= 0 ? key.slice(idx + 2) : key;
}

export function resolveMessage(
  key: MessageKey,
  params?: Record<string, string | number>,
  locale: ResolvedLocale = syncedLocaleSnapshot,
  overrideCatalog?: Catalog
): string {
  const sourceCatalog = overrideCatalog ?? catalog;
  const message: MessageValue | undefined =
    locale === 'zh' ? undefined : (sourceCatalog[key] ?? (en as Catalog)[key]);
  const template =
    message === undefined
      ? stripKeyContext(key as string)
      : typeof message === 'string'
        ? message
        : selectPluralForm(
            message,
            typeof params?.count === 'number' ? params.count : 0,
            locale
          );
  return interpolate(template, params);
}

export function t(key: MessageKey, params?: Record<string, string | number>): string {
  return resolveMessage(key, params);
}

export function useLocale(): ResolvedLocale {
  return useSyncExternalStore(subscribeLanguage, getLocale, getLocale);
}

export function useUiLanguage(): UiLanguage {
  return useSyncExternalStore(subscribeLanguage, getUiLanguage, getUiLanguage);
}

export function useT(): (key: MessageKey, params?: Record<string, string | number>) => string {
  useSyncExternalStore(subscribeLanguage, getLocale, getLocale);
  return t;
}

setFormatLocaleProvider(() => syncedLocaleSnapshot);

function applyMode(mode: UiLanguage, persist: boolean): void {
  currentMode = mode;
  currentLocale = resolveUiLanguage(mode);
  if (persist) writeStoredMode(mode);
  if (activeLoadLocale !== currentLocale) {
    activeLoadLocale = currentLocale;
    loadPromise = loadCatalog(currentLocale);
  }
  emit();
}

export function setUiLanguage(mode: UiLanguage): void {
  if (!isUiLanguage(mode)) {
    applyMode('auto', true);
    return;
  }
  applyMode(mode, true);
}

let onStorage: ((event: StorageEvent) => void) | null = null;
let onLanguageChange: (() => void) | null = null;

export function initI18n(): () => void {
  if (typeof window === 'undefined') return () => {};
  const stored = readStoredMode();
  applyMode(stored, false);

  if (!listenersAttached) {
    listenersAttached = true;
    onStorage = (event: StorageEvent) => {
      if (event.key !== STORAGE_KEY) return;
      const next = readStoredMode();
      if (next !== currentMode) applyMode(next, false);
    };
    window.addEventListener('storage', onStorage);

    const systemLanguages = typeof navigator !== 'undefined' ? navigator.languages : undefined;
    let lastSystemSignature = systemLanguages ? systemLanguages.join(',') : '';
    onLanguageChange = () => {
      if (currentMode !== 'auto') return;
      const signature =
        typeof navigator !== 'undefined' && navigator.languages
          ? navigator.languages.join(',')
          : '';
      if (signature === lastSystemSignature) return;
      lastSystemSignature = signature;
      applyMode('auto', false);
    };
    window.addEventListener('languagechange', onLanguageChange);
  }

  return () => {
    if (!listenersAttached) return;
    listenersAttached = false;
    if (onStorage) window.removeEventListener('storage', onStorage);
    if (onLanguageChange) window.removeEventListener('languagechange', onLanguageChange);
    onStorage = null;
    onLanguageChange = null;
  };
}

/** Resolve a language tag from the system (used by the first-frame inline script convention). */
export { FALLBACK_LOCALE };

export function getResolvedLocaleTag(): string {
  return languageTag(currentLocale);
}

export function getSystemLocaleFallback(): ResolvedLocale {
  return detectSystemLocale();
}

export function waitForCatalog(): Promise<void> {
  return loadPromise ?? Promise.resolve();
}
