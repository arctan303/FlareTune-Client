// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest';
import {
  formatColon,
  formatList,
  getLocale,
  getUiLanguage,
  initI18n,
  languageTag,
  matchUiLanguage,
  resolveMessage,
  setUiLanguage,
  STORAGE_KEY,
  t,
  waitForCatalog,
} from './index';

describe('i18n runtime', () => {
  beforeEach(() => {
    window.localStorage.setItem(STORAGE_KEY, 'zh');
    initI18n();
  });

  it('matches BCP-47 tags and maps zh-Hant variants', () => {
    expect(matchUiLanguage('zh-CN')).toBe('zh');
    expect(matchUiLanguage('zh-TW')).toBe('zh-Hant');
    expect(matchUiLanguage('zh-HK')).toBe('zh-Hant');
    expect(matchUiLanguage('zh-Hant')).toBe('zh-Hant');
    expect(matchUiLanguage('en-US')).toBe('en');
    expect(matchUiLanguage('ja-JP')).toBe('ja');
    expect(matchUiLanguage('ko-KR')).toBe('ko');
    expect(matchUiLanguage('fr-FR')).toBeNull();
    expect(languageTag('zh')).toBe('zh-CN');
    expect(languageTag('zh-Hant')).toBe('zh-Hant');
  });

  it('returns Chinese key in zh locale and falls back to en for other locales', () => {
    expect(t('跟随系统')).toBe('跟随系统');
    expect(resolveMessage('跟随系统', undefined, 'en', {})).toBe('Follow system');
    expect(resolveMessage('跟随系统', undefined, 'ja', {})).toBe('Follow system');
  });

  it('interpolates named parameters and keeps missing placeholders', () => {
    expect(
      resolveMessage('共 {p0} 首', { p0: 3 }, 'en', {
        '共 {p0} 首': '{p0} tracks',
      })
    ).toBe('3 tracks');
    expect(
      resolveMessage('共 {p0} 首', undefined, 'en', { '共 {p0} 首': '{p0} tracks' })
    ).toBe('{p0} tracks');
  });

  it('selects plural forms via Intl.PluralRules', () => {
    expect(resolveMessage('{p0} 首歌曲', { p0: 1, count: 1 }, 'en', {})).toBe('1 song');
    expect(resolveMessage('{p0} 首歌曲', { p0: 2, count: 2 }, 'en', {})).toBe('2 songs');
    expect(resolveMessage('{p0} 首歌曲', { p0: 1 }, 'zh', {})).toBe('1 首歌曲');
  });

  it('switches language without reload and syncs documentElement.lang', async () => {
    setUiLanguage('ja');
    await waitForCatalog();
    expect(getUiLanguage()).toBe('ja');
    expect(getLocale()).toBe('ja');
    expect(document.documentElement.lang).toBe('ja');
    expect(document.documentElement.getAttribute('data-locale')).toBe('ja');
    expect(t('跟随系统')).toBe('システムに合わせる');

    setUiLanguage('zh');
    await waitForCatalog();
    expect(document.documentElement.lang).toBe('zh-CN');
    expect(t('跟随系统')).toBe('跟随系统');
  });

  it('treats invalid stored values as auto', () => {
    window.localStorage.setItem(STORAGE_KEY, 'xx-invalid');
    initI18n();
    expect(getUiLanguage()).toBe('auto');
  });

  it('formats locale-aware list separators and inline colons', async () => {
    setUiLanguage('en');
    await waitForCatalog();
    expect(formatList(['A', 'B', 'C'])).toBe('A, B, & C');
    expect(formatColon()).toBe(': ');

    setUiLanguage('ja');
    await waitForCatalog();
    expect(formatList(['A', 'B', 'C'])).toBe('A、B、C');
    expect(formatColon()).toBe('：');
  });

  it('keeps the latest language when switches race', async () => {
    const first = (async () => {
      setUiLanguage('ja');
      await waitForCatalog();
    })();
    const second = (async () => {
      setUiLanguage('ko');
      await waitForCatalog();
    })();
    await Promise.all([first, second]);
    expect(getLocale()).toBe('ko');
    expect(t('跟随系统')).toBe('시스템 설정 따르기');
  });

  it('strips context prefix from disambiguated keys in zh and resolves translated form in en', () => {
    expect(resolveMessage('定时关闭::关闭', undefined, 'zh')).toBe('关闭');
    expect(resolveMessage('定时关闭::关闭', undefined, 'en')).toBe('Off');
  });
});
