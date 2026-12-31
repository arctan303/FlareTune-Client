// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  getLocale,
  languageTag,
  setUiLanguage,
  STORAGE_KEY,
  t,
  waitForCatalog,
  type ResolvedLocale,
} from './index';

vi.mock('../lib/ipc', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../lib/ipc')>();
  return {
    ...actual,
    isTauriRuntime: () => false,
    windowGetNativePrefs: vi.fn(async () => ({ closeToTray: false, autoHideFullscreen: false })),
    listenNativePrefsChanged: vi.fn(async () => () => {}),
  };
});

const { SettingsView } = await import('../components/views/SettingsView');

const LOCALES: ResolvedLocale[] = ['zh', 'zh-Hant', 'en', 'ja', 'ko'];
let previous: string | null;

afterEach(() => {
  if (previous === null) window.localStorage.removeItem(STORAGE_KEY);
  else window.localStorage.setItem(STORAGE_KEY, previous);
  act(() => setUiLanguage('zh'));
});

describe('SettingsView locale smoke', () => {
  it.each(LOCALES)('renders the language selector in %s', async (locale) => {
    previous = window.localStorage.getItem(STORAGE_KEY);
    await act(async () => {
      setUiLanguage(locale);
      await waitForCatalog();
    });
    expect(getLocale()).toBe(locale);
    expect(document.documentElement.lang).toBe(languageTag(locale));

    await act(async () => {
      render(<SettingsView />);
    });
    expect(screen.getByText(t('界面语言'))).toBeInTheDocument();
    expect(screen.getByText(t('跟随系统'))).toBeInTheDocument();
  });

  it('switches labels without reload', async () => {
    previous = window.localStorage.getItem(STORAGE_KEY);
    act(() => setUiLanguage('zh'));
    await act(async () => {
      render(<SettingsView />);
    });
    expect(screen.getByText('界面语言')).toBeInTheDocument();

    await act(async () => {
      setUiLanguage('en');
      await waitForCatalog();
    });
    expect(document.documentElement.lang).toBe('en');
    expect(screen.getByText(t('界面语言'))).toBeInTheDocument();
    expect(screen.queryByText('界面语言')).not.toBeInTheDocument();
  });
});
