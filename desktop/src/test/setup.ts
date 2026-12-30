import '@testing-library/jest-dom/vitest';
import { initI18n, STORAGE_KEY } from '../i18n';

// Existing component assertions are written in Simplified Chinese; pin tests to zh.
if (typeof window !== 'undefined') {
  try {
    window.localStorage.setItem(STORAGE_KEY, 'zh');
  } catch {
    // ignore storage errors
  }
  initI18n();
}

if (
  typeof window !== 'undefined' &&
  typeof window.matchMedia !== 'function'
) {
  window.matchMedia = ((query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addEventListener: () => {},
    removeEventListener: () => {},
    addListener: () => {},
    removeListener: () => {},
    dispatchEvent: () => false,
  })) as unknown as typeof window.matchMedia;
}
