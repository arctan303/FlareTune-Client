// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import {
  getLocale,
  languageTag,
  setUiLanguage,
  STORAGE_KEY,
  t,
  waitForCatalog,
  type ResolvedLocale,
} from './index';
import { ErrorState } from '../components/common/ErrorState';
import { ToastViewport } from '../components/common/ToastViewport';
import { showToast, useToastStore } from '../stores/toastStore';

const LOCALES: ResolvedLocale[] = ['zh', 'zh-Hant', 'en', 'ja', 'ko'];
let previous: string | null;

beforeEach(() => {
  previous = window.localStorage.getItem(STORAGE_KEY);
  window.localStorage.setItem(STORAGE_KEY, 'zh');
  act(() => {
    setUiLanguage('zh');
    useToastStore.getState().clear();
  });
});

afterEach(() => {
  act(() => useToastStore.getState().clear());
  if (previous === null) window.localStorage.removeItem(STORAGE_KEY);
  else window.localStorage.setItem(STORAGE_KEY, previous);
  act(() => setUiLanguage('zh'));
});

describe('five-locale render smoke', () => {
  it.each(LOCALES)('renders error state and toasts in %s', async (locale) => {
    await act(async () => {
      setUiLanguage(locale);
      await waitForCatalog();
    });
    expect(getLocale()).toBe(locale);
    expect(document.documentElement.lang).toBe(languageTag(locale));

    render(
      <>
        <ErrorState onRetry={() => {}} />
        <ToastViewport />
      </>
    );

    expect(screen.getByText(t('加载失败'))).toBeInTheDocument();
    expect(screen.getByRole('button', { name: t('重试') })).toBeInTheDocument();

    if (locale !== 'zh') {
      expect(t('加载失败')).not.toBe('加载失败');
      expect(t('重试')).not.toBe('重试');
    }
  });

  it('redraws mounted toasts when switching languages without reload', async () => {
    render(<ToastViewport />);
    await act(async () => {
      showToast('error', '播放失败', { durationMs: 0 });
    });
    expect(screen.getByRole('alert')).toHaveTextContent('播放失败');

    await act(async () => {
      setUiLanguage('en');
      await waitForCatalog();
    });
    expect(screen.getByRole('alert')).toHaveTextContent(t('播放失败'));
    expect(screen.getByRole('alert')).not.toHaveTextContent('播放失败');
    expect(document.documentElement.lang).toBe('en');
  });
});
