/**
 * Soft client-API-generation compatibility policy (never blocks login or playback).
 *
 * The server reports an optional integer `clientApiVersion` via `/api/instance/status`.
 * Servers prior to this field (e.g. 1.1.2) omit it and default to `1`.
 * Each client ships its own `ADAPTED_CLIENT_API_VERSION`:
 * - equal -> no banner;
 * - serverApiVersion > adapted -> non-modal info banner recommending client update;
 * - serverApiVersion < adapted -> non-modal info banner pointing to server upgrade guide;
 * - not yet probed (null) -> fail open (no banner, no error, never sign out).
 */
export const DEFAULT_CLIENT_API_VERSION = 1;
export const ADAPTED_CLIENT_API_VERSION = 1;

export const CLIENT_DOWNLOAD_URL_ZH = 'https://flaretune.arcinks.com/download/';
export const CLIENT_DOWNLOAD_URL_EN = 'https://flaretune.arcinks.com/en/download/';
export const SERVER_VERSIONS_URL_ZH = 'https://flaretune.arcinks.com/server/versions/';
export const SERVER_VERSIONS_URL_EN = 'https://flaretune.arcinks.com/en/server/versions/';

export function clientDownloadUrlForLocale(locale: string): string {
  return locale === 'en' ? CLIENT_DOWNLOAD_URL_EN : CLIENT_DOWNLOAD_URL_ZH;
}

export function serverVersionsUrlForLocale(locale: string): string {
  return locale === 'en' ? SERVER_VERSIONS_URL_EN : SERVER_VERSIONS_URL_ZH;
}

/** Normalize an optional server `clientApiVersion` to a positive integer (defaults to 1). */
export function resolveServerApiVersion(raw: number | null | undefined): number {
  if (typeof raw === 'number' && Number.isInteger(raw) && raw >= 1) {
    return raw;
  }
  return DEFAULT_CLIENT_API_VERSION;
}

export interface ServerCompatibilityNotice {
  serverApiVersion: number;
  adaptedApiVersion: number;
  direction: 'server_newer' | 'server_older';
}

export function evaluateServerCompatibility(
  serverApiVersion: number | null | undefined,
  adaptedApiVersion: number = ADAPTED_CLIENT_API_VERSION
): ServerCompatibilityNotice | null {
  if (serverApiVersion === null || serverApiVersion === undefined) return null;
  if (
    !Number.isInteger(serverApiVersion) ||
    serverApiVersion < 1 ||
    !Number.isInteger(adaptedApiVersion) ||
    adaptedApiVersion < 1
  ) {
    return null;
  }
  if (serverApiVersion === adaptedApiVersion) return null;
  return {
    serverApiVersion,
    adaptedApiVersion,
    direction: serverApiVersion > adaptedApiVersion ? 'server_newer' : 'server_older',
  };
}

export function compatComboKey(serverApiVersion: number, adaptedApiVersion: number): string {
  return `${serverApiVersion}::${adaptedApiVersion}`;
}

const DISMISSED_COMBO_KEY = 'flaretune.desktop.compatBannerDismissed';

export function readDismissedCompatCombo(): string | null {
  if (typeof window === 'undefined') return null;
  try {
    return window.localStorage.getItem(DISMISSED_COMBO_KEY);
  } catch {
    return null;
  }
}

export function writeDismissedCompatCombo(comboKey: string): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(DISMISSED_COMBO_KEY, comboKey);
  } catch {
    // ignore storage quota / privacy mode failures
  }
}
