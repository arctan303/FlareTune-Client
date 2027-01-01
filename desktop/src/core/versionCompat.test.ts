// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest';
import {
  ADAPTED_CLIENT_API_VERSION,
  DEFAULT_CLIENT_API_VERSION,
  clientDownloadUrlForLocale,
  compatComboKey,
  evaluateServerCompatibility,
  readDismissedCompatCombo,
  resolveServerApiVersion,
  serverVersionsUrlForLocale,
  writeDismissedCompatCombo,
} from './versionCompat';

describe('versionCompat clientApiVersion soft comparison', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('defaults missing or invalid server clientApiVersion to 1', () => {
    expect(resolveServerApiVersion(undefined)).toBe(DEFAULT_CLIENT_API_VERSION);
    expect(resolveServerApiVersion(null)).toBe(1);
    expect(resolveServerApiVersion(0)).toBe(1);
    expect(resolveServerApiVersion(-2)).toBe(1);
    expect(resolveServerApiVersion(1.5)).toBe(1);
    expect(resolveServerApiVersion(Number.NaN)).toBe(1);
    expect(resolveServerApiVersion(2)).toBe(2);
  });

  it('never prompts when serverApiVersion matches adaptedApiVersion', () => {
    expect(evaluateServerCompatibility(1, ADAPTED_CLIENT_API_VERSION)).toBeNull();
    expect(evaluateServerCompatibility(2, 2)).toBeNull();
  });

  it('flags server_newer and server_older across API generations without blocking', () => {
    expect(evaluateServerCompatibility(2, 1)).toEqual({
      serverApiVersion: 2,
      adaptedApiVersion: 1,
      direction: 'server_newer',
    });
    expect(evaluateServerCompatibility(1, 2)).toEqual({
      serverApiVersion: 1,
      adaptedApiVersion: 2,
      direction: 'server_older',
    });
  });

  it('fails open (null) when not probed or given invalid values', () => {
    expect(evaluateServerCompatibility(null)).toBeNull();
    expect(evaluateServerCompatibility(undefined)).toBeNull();
    expect(evaluateServerCompatibility(0, 1)).toBeNull();
    expect(evaluateServerCompatibility(2, 0)).toBeNull();
  });

  it('persists dismissed combo per (serverApiVersion, adaptedApiVersion) and exposes locale URLs', () => {
    const key = compatComboKey(2, 1);
    writeDismissedCompatCombo(key);
    expect(readDismissedCompatCombo()).toBe(key);
    expect(compatComboKey(3, 1)).not.toBe(key);
    expect(clientDownloadUrlForLocale('en')).toBe('https://flaretune.arcinks.com/en/download/');
    expect(clientDownloadUrlForLocale('zh')).toBe('https://flaretune.arcinks.com/download/');
    expect(clientDownloadUrlForLocale('ja')).toBe('https://flaretune.arcinks.com/download/');
    expect(serverVersionsUrlForLocale('en')).toBe('https://flaretune.arcinks.com/en/server/versions/');
    expect(serverVersionsUrlForLocale('zh')).toBe('https://flaretune.arcinks.com/server/versions/');
    expect(serverVersionsUrlForLocale('ja')).toBe('https://flaretune.arcinks.com/server/versions/');
  });
});
