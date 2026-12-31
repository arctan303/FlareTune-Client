import { create } from 'zustand';
import {
  getUiLanguage,
  initI18n,
  setUiLanguage,
  subscribeLanguage,
  type UiLanguage,
} from '../i18n';

interface LanguageStoreState {
  mode: UiLanguage;
  setMode: (mode: UiLanguage) => void;
  initLanguage: () => () => void;
}

export const useLanguageStore = create<LanguageStoreState>((set) => ({
  mode: getUiLanguage(),
  setMode: (mode) => {
    setUiLanguage(mode);
    set({ mode });
  },
  initLanguage: () => {
    const cleanup = initI18n();
    set({ mode: getUiLanguage() });
    const unsubscribe = subscribeLanguage(() => set({ mode: getUiLanguage() }));
    return () => {
      unsubscribe();
      cleanup();
    };
  },
}));
