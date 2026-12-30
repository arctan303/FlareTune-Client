import { create } from 'zustand';
import type { MessageKey } from '../i18n';

export type LyricsAlign = 'left' | 'center' | 'right' | 'staggered';
export type LyricsLayout = 'single' | 'double';
export type LyricsColorPresetId = 'gold' | 'cyan' | 'sky' | 'rose' | 'white' | 'custom';

export interface LyricsColorPreset {
  id: Exclude<LyricsColorPresetId, 'custom'>;
  label: MessageKey;
  swatch: string;
  activeColor: string;
  activeGradient?: string;
  inactiveColor: string;
}

export const LYRICS_PRIMARY_STROKE_COLOR = 'rgba(24, 24, 27, 0.56)';
export const LYRICS_SECONDARY_STROKE_COLOR = 'rgba(24, 24, 27, 0.50)';
/** Resolved from the active locale's CSS font stack so CJK lyrics use native glyphs. */
export const LYRICS_FONT_FAMILY = 'var(--ft-font-lyrics)';

export const LYRICS_COLOR_PRESETS: Record<
  Exclude<LyricsColorPresetId, 'custom'>,
  LyricsColorPreset
> = {
  gold: {
    id: 'gold',
    label: '经典金黄',
    swatch: 'linear-gradient(135deg, #fff380 0%, #f59e0b 100%)',
    activeColor: '#ffd60a',
    activeGradient: 'linear-gradient(180deg, #fff59d 0%, #ffd60a 52%, #f59e0b 100%)',
    inactiveColor: '#ffffff',
  },
  cyan: {
    id: 'cyan',
    label: '霓虹青',
    swatch: 'linear-gradient(135deg, #67e8f9 0%, #06b6d4 100%)',
    activeColor: '#22d3ee',
    activeGradient: 'linear-gradient(180deg, #cffafe 0%, #22d3ee 52%, #06b6d4 100%)',
    inactiveColor: '#ffffff',
  },
  sky: {
    id: 'sky',
    label: '天空蓝',
    swatch: 'linear-gradient(135deg, #7dd3fc 0%, #0284c7 100%)',
    activeColor: '#38bdf8',
    activeGradient: 'linear-gradient(180deg, #e0f2fe 0%, #38bdf8 52%, #0284c7 100%)',
    inactiveColor: '#ffffff',
  },
  rose: {
    id: 'rose',
    label: '珊瑚粉',
    swatch: 'linear-gradient(135deg, #fda4af 0%, #e11d48 100%)',
    activeColor: '#fb7185',
    activeGradient: 'linear-gradient(180deg, #ffe4e6 0%, #fb7185 52%, #e11d48 100%)',
    inactiveColor: '#ffffff',
  },
  white: {
    id: 'white',
    label: '极简纯白',
    swatch: 'linear-gradient(135deg, #ffffff 0%, #cbd5e1 100%)',
    activeColor: '#ffffff',
    inactiveColor: '#cbd5e1',
  },
};

export interface LyricsSettingsValues {
  fontSize: number;
  align: LyricsAlign;
  layout: LyricsLayout;
  showTranslation: boolean;
  colorPreset: LyricsColorPresetId;
  activeColor: string;
  inactiveColor: string;
  opacity: number;
}

const STORAGE_KEY = 'flaretune_desktop_lyrics_settings_v1';

const DEFAULT_SETTINGS: LyricsSettingsValues = {
  fontSize: 28,
  align: 'center',
  layout: 'double',
  showTranslation: true,
  colorPreset: 'gold',
  activeColor: '#ffd60a',
  inactiveColor: '#ffffff',
  opacity: 0.98,
};

function clampFontSize(v: number): number {
  if (!Number.isFinite(v)) return DEFAULT_SETTINGS.fontSize;
  return Math.max(18, Math.min(52, Math.round(v)));
}

function clampOpacity(v: number): number {
  if (!Number.isFinite(v)) return DEFAULT_SETTINGS.opacity;
  return Math.max(0.6, Math.min(1, Math.round(v * 100) / 100));
}

function normalizeHexColor(value: unknown, fallback: string): string {
  if (typeof value !== 'string') return fallback;
  const trimmed = value.trim();
  if (/^#[0-9a-fA-F]{6}$/.test(trimmed)) return trimmed.toLowerCase();
  if (/^#[0-9a-fA-F]{3}$/.test(trimmed)) {
    const [, r, g, b] = trimmed.toLowerCase();
    return `#${r}${r}${g}${g}${b}${b}`;
  }
  return fallback;
}

function loadPersistedSettings(): LyricsSettingsValues {
  if (typeof window === 'undefined') return { ...DEFAULT_SETTINGS };
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return { ...DEFAULT_SETTINGS };
    const parsed = JSON.parse(raw) as Partial<LyricsSettingsValues>;
    const layout: LyricsLayout =
      parsed.layout === 'single' || parsed.layout === 'double'
        ? parsed.layout
        : DEFAULT_SETTINGS.layout;
    const rawAlign: LyricsAlign =
      parsed.align === 'left' ||
      parsed.align === 'center' ||
      parsed.align === 'right' ||
      parsed.align === 'staggered'
        ? parsed.align
        : DEFAULT_SETTINGS.align;
    const align: LyricsAlign =
      layout === 'single' && rawAlign === 'staggered' ? 'center' : rawAlign;

    let colorPreset: LyricsColorPresetId = DEFAULT_SETTINGS.colorPreset;
    let activeColor = DEFAULT_SETTINGS.activeColor;
    let inactiveColor = DEFAULT_SETTINGS.inactiveColor;

    if (parsed.colorPreset === 'custom') {
      colorPreset = 'custom';
      activeColor = normalizeHexColor(parsed.activeColor, DEFAULT_SETTINGS.activeColor);
      inactiveColor = normalizeHexColor(parsed.inactiveColor, DEFAULT_SETTINGS.inactiveColor);
    } else if (parsed.colorPreset && parsed.colorPreset in LYRICS_COLOR_PRESETS) {
      const presetId = parsed.colorPreset as Exclude<LyricsColorPresetId, 'custom'>;
      const preset = LYRICS_COLOR_PRESETS[presetId];
      colorPreset = presetId;
      activeColor = preset.activeColor;
      inactiveColor = preset.inactiveColor;
    }

    return {
      fontSize: clampFontSize(parsed.fontSize ?? DEFAULT_SETTINGS.fontSize),
      align,
      layout,
      showTranslation:
        typeof parsed.showTranslation === 'boolean'
          ? parsed.showTranslation
          : DEFAULT_SETTINGS.showTranslation,
      colorPreset,
      activeColor,
      inactiveColor,
      opacity: clampOpacity(parsed.opacity ?? DEFAULT_SETTINGS.opacity),
    };
  } catch {
    return { ...DEFAULT_SETTINGS };
  }
}

function persistSettings(values: LyricsSettingsValues): void {
  if (typeof window === 'undefined') return;
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(values));
  } catch {
    // ignore storage quota errors
  }
}

interface LyricsSettingsStore extends LyricsSettingsValues {
  setFontSize: (fontSize: number) => void;
  setAlign: (align: LyricsAlign) => void;
  setLayout: (layout: LyricsLayout) => void;
  setShowTranslation: (showTranslation: boolean) => void;
  setColorPreset: (colorPreset: Exclude<LyricsColorPresetId, 'custom'>) => void;
  setActiveColor: (color: string) => void;
  setInactiveColor: (color: string) => void;
  setOpacity: (opacity: number) => void;
  resetDefaults: () => void;
}

function extractValues(state: LyricsSettingsValues): LyricsSettingsValues {
  return {
    fontSize: state.fontSize,
    align: state.align,
    layout: state.layout,
    showTranslation: state.showTranslation,
    colorPreset: state.colorPreset,
    activeColor: state.activeColor,
    inactiveColor: state.inactiveColor,
    opacity: state.opacity,
  };
}

export const useLyricsSettingsStore = create<LyricsSettingsStore>((set, get) => ({
  ...loadPersistedSettings(),

  setFontSize: (fontSize) => {
    const next = clampFontSize(fontSize);
    set({ fontSize: next });
    persistSettings({ ...extractValues(get()), fontSize: next });
  },

  setAlign: (align) => {
    set({ align });
    persistSettings({ ...extractValues(get()), align });
  },

  setLayout: (layout) => {
    const nextAlign =
      layout === 'single' && get().align === 'staggered' ? 'center' : get().align;
    set({ layout, align: nextAlign });
    persistSettings({ ...extractValues(get()), layout, align: nextAlign });
  },

  setShowTranslation: (showTranslation) => {
    set({ showTranslation });
    persistSettings({ ...extractValues(get()), showTranslation });
  },

  setColorPreset: (colorPreset) => {
    const preset = LYRICS_COLOR_PRESETS[colorPreset];
    if (!preset) return;
    set({
      colorPreset,
      activeColor: preset.activeColor,
      inactiveColor: preset.inactiveColor,
    });
    persistSettings({
      ...extractValues(get()),
      colorPreset,
      activeColor: preset.activeColor,
      inactiveColor: preset.inactiveColor,
    });
  },

  setActiveColor: (color) => {
    const next = normalizeHexColor(color, get().activeColor);
    set({ colorPreset: 'custom', activeColor: next });
    persistSettings({ ...extractValues(get()), colorPreset: 'custom', activeColor: next });
  },

  setInactiveColor: (color) => {
    const next = normalizeHexColor(color, get().inactiveColor);
    set({ colorPreset: 'custom', inactiveColor: next });
    persistSettings({ ...extractValues(get()), colorPreset: 'custom', inactiveColor: next });
  },

  setOpacity: (opacity) => {
    const next = clampOpacity(opacity);
    set({ opacity: next });
    persistSettings({ ...extractValues(get()), opacity: next });
  },

  resetDefaults: () => {
    set({ ...DEFAULT_SETTINGS });
    persistSettings({ ...DEFAULT_SETTINGS });
  },
}));

// Sync desktop lyrics style changes immediately across windows (main <-> lyrics)
if (typeof window !== 'undefined') {
  window.addEventListener('storage', (e) => {
    if (e.key === STORAGE_KEY || e.key === null) {
      useLyricsSettingsStore.setState(loadPersistedSettings());
    }
  });
}
