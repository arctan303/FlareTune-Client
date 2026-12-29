import { create } from 'zustand';

export type LyricsFontWeight = 600 | 700;
export type LyricsAlign = 'left' | 'center' | 'right';
export type LyricsLayout = 'single' | 'double';
export type LyricsColorPresetId = 'platinum' | 'cyan' | 'amber' | 'pure';

export interface LyricsColorPreset {
  id: LyricsColorPresetId;
  label: string;
  swatch: string;
  activeColor: string;
  inactiveColor: string;
  strokeColor: string;
  glowColor: string;
  translationColor: string;
  nextLineColor: string;
}

export const LYRICS_COLOR_PRESETS: Record<LyricsColorPresetId, LyricsColorPreset> = {
  platinum: {
    id: 'platinum',
    label: '经典白金',
    swatch: 'linear-gradient(135deg, #ffffff 0%, #cbd5e1 100%)',
    activeColor: '#ffffff',
    inactiveColor: 'rgba(226, 232, 240, 0.78)',
    strokeColor: 'rgba(9, 9, 11, 0.92)',
    glowColor: 'rgba(255, 255, 255, 0.28)',
    translationColor: 'rgba(241, 245, 249, 0.9)',
    nextLineColor: 'rgba(203, 213, 225, 0.72)',
  },
  cyan: {
    id: 'cyan',
    label: '霓虹青',
    swatch: 'linear-gradient(135deg, #22d3ee 0%, #38f2e6 100%)',
    activeColor: '#38f2e6',
    inactiveColor: 'rgba(224, 242, 254, 0.76)',
    strokeColor: 'rgba(4, 22, 34, 0.95)',
    glowColor: 'rgba(56, 242, 230, 0.36)',
    translationColor: 'rgba(207, 250, 254, 0.9)',
    nextLineColor: 'rgba(186, 230, 253, 0.72)',
  },
  amber: {
    id: 'amber',
    label: '暖琥珀',
    swatch: 'linear-gradient(135deg, #fbbf24 0%, #f59e0b 100%)',
    activeColor: '#fbbf24',
    inactiveColor: 'rgba(254, 243, 199, 0.76)',
    strokeColor: 'rgba(26, 15, 4, 0.95)',
    glowColor: 'rgba(251, 191, 36, 0.34)',
    translationColor: 'rgba(254, 243, 199, 0.92)',
    nextLineColor: 'rgba(253, 230, 138, 0.72)',
  },
  pure: {
    id: 'pure',
    label: '纯白高对比',
    swatch: 'linear-gradient(135deg, #ffffff 0%, #f4f4f5 50%, #18181b 100%)',
    activeColor: '#ffffff',
    inactiveColor: 'rgba(255, 255, 255, 0.74)',
    strokeColor: 'rgba(0, 0, 0, 0.98)',
    glowColor: 'rgba(0, 0, 0, 0.5)',
    translationColor: 'rgba(255, 255, 255, 0.94)',
    nextLineColor: 'rgba(244, 244, 245, 0.78)',
  },
};

export interface LyricsSettingsValues {
  fontSize: number;
  fontWeight: LyricsFontWeight;
  align: LyricsAlign;
  layout: LyricsLayout;
  showTranslation: boolean;
  colorPreset: LyricsColorPresetId;
  strokeWidth: number;
  opacity: number;
}

const STORAGE_KEY = 'flaretune_desktop_lyrics_settings_v1';

const DEFAULT_SETTINGS: LyricsSettingsValues = {
  fontSize: 28,
  fontWeight: 700,
  align: 'center',
  layout: 'double',
  showTranslation: true,
  colorPreset: 'platinum',
  strokeWidth: 2,
  opacity: 0.96,
};

function clampFontSize(v: number): number {
  if (!Number.isFinite(v)) return DEFAULT_SETTINGS.fontSize;
  return Math.max(18, Math.min(48, Math.round(v)));
}

function clampStrokeWidth(v: number): number {
  if (!Number.isFinite(v)) return DEFAULT_SETTINGS.strokeWidth;
  return Math.max(1, Math.min(3, Math.round(v)));
}

function clampOpacity(v: number): number {
  if (!Number.isFinite(v)) return DEFAULT_SETTINGS.opacity;
  return Math.max(0.6, Math.min(1, Math.round(v * 100) / 100));
}

function loadPersistedSettings(): LyricsSettingsValues {
  if (typeof window === 'undefined') return { ...DEFAULT_SETTINGS };
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return { ...DEFAULT_SETTINGS };
    const parsed = JSON.parse(raw) as Partial<LyricsSettingsValues>;
    return {
      fontSize: clampFontSize(parsed.fontSize ?? DEFAULT_SETTINGS.fontSize),
      fontWeight: parsed.fontWeight === 600 || parsed.fontWeight === 700 ? parsed.fontWeight : DEFAULT_SETTINGS.fontWeight,
      align:
        parsed.align === 'left' || parsed.align === 'center' || parsed.align === 'right'
          ? parsed.align
          : DEFAULT_SETTINGS.align,
      layout: parsed.layout === 'single' || parsed.layout === 'double' ? parsed.layout : DEFAULT_SETTINGS.layout,
      showTranslation:
        typeof parsed.showTranslation === 'boolean'
          ? parsed.showTranslation
          : DEFAULT_SETTINGS.showTranslation,
      colorPreset:
        parsed.colorPreset && parsed.colorPreset in LYRICS_COLOR_PRESETS
          ? parsed.colorPreset
          : DEFAULT_SETTINGS.colorPreset,
      strokeWidth: clampStrokeWidth(parsed.strokeWidth ?? DEFAULT_SETTINGS.strokeWidth),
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
  setFontWeight: (fontWeight: LyricsFontWeight) => void;
  setAlign: (align: LyricsAlign) => void;
  setLayout: (layout: LyricsLayout) => void;
  setShowTranslation: (showTranslation: boolean) => void;
  setColorPreset: (colorPreset: LyricsColorPresetId) => void;
  setStrokeWidth: (strokeWidth: number) => void;
  setOpacity: (opacity: number) => void;
  resetDefaults: () => void;
}

function extractValues(state: LyricsSettingsValues): LyricsSettingsValues {
  return {
    fontSize: state.fontSize,
    fontWeight: state.fontWeight,
    align: state.align,
    layout: state.layout,
    showTranslation: state.showTranslation,
    colorPreset: state.colorPreset,
    strokeWidth: state.strokeWidth,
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

  setFontWeight: (fontWeight) => {
    set({ fontWeight });
    persistSettings({ ...extractValues(get()), fontWeight });
  },

  setAlign: (align) => {
    set({ align });
    persistSettings({ ...extractValues(get()), align });
  },

  setLayout: (layout) => {
    set({ layout });
    persistSettings({ ...extractValues(get()), layout });
  },

  setShowTranslation: (showTranslation) => {
    set({ showTranslation });
    persistSettings({ ...extractValues(get()), showTranslation });
  },

  setColorPreset: (colorPreset) => {
    set({ colorPreset });
    persistSettings({ ...extractValues(get()), colorPreset });
  },

  setStrokeWidth: (strokeWidth) => {
    const next = clampStrokeWidth(strokeWidth);
    set({ strokeWidth: next });
    persistSettings({ ...extractValues(get()), strokeWidth: next });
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
