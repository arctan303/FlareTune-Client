import { t as translate } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import { SOURCES_ERROR_KEY } from '../../i18n/keys';
import { useCallback, useEffect, useRef, useState } from 'react';
import { ChevronDown, ExternalLink, Loader2, LogOut, RotateCcw, Trash2 } from 'lucide-react';
import {
  appGetStorageInfo,
  audioClearCache,
  audioGetCacheStats,
  audioSetCacheLimit,
  isTauriRuntime,
  listenNativePrefsChanged,
  lyricsSetAutoHideFullscreen,
  windowGetNativePrefs,
  windowSetCloseToTray,
} from '../../lib/ipc';
import { formatFileSize, getQualityLabel } from '../../lib/media';
import { LOCALE_NATIVE_NAMES, useLocale, type MessageKey, type UiLanguage } from '../../i18n';
import { useAuthStore } from '../../stores/authStore';
import { useLanguageStore } from '../../stores/languageStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import {
  useShowSourceBadges,
  writeStoredShowSourceBadges,
} from '../../stores/sourceBadgePreference';
import { useThemeStore, type ThemeMode } from '../../stores/themeStore';
import {
  LYRICS_COLOR_PRESETS,
  LYRICS_FONT_FAMILY,
  LYRICS_PRIMARY_STROKE_COLOR,
  LYRICS_SECONDARY_STROKE_COLOR,
  useLyricsSettingsStore,
  type LyricsAlign,
  type LyricsColorPresetId,
  type LyricsLayout,
} from '../../stores/lyricsSettingsStore';
import { formatSleepRemaining, useSleepTimerStore } from '../../stores/sleepTimerStore';
import type { AudioQuality, NativePrefs, StorageInfo } from '../../types/ipc';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { ErrorState } from '../common/ErrorState';
import { ConfirmDialog } from '../common/Modal';
import { showToast, toastError } from '../../stores/toastStore';
import { ToggleSwitch } from '../common/ToggleSwitch';

interface SelectOption<T extends string> {
  id: T;
  label: MessageKey;
}

const THEME_OPTIONS: Array<SelectOption<ThemeMode>> = [
  { id: 'system', label: "跟随系统" },
  { id: 'light', label: "浅色" },
  { id: 'dark', label: "深色" },
];

const SLEEP_TIMER_OPTIONS: Array<SelectOption<string>> = [
  { id: 'off', label: "定时关闭::关闭" },
  { id: '15', label: "15 分钟" },
  { id: '30', label: "30 分钟" },
  { id: '60', label: "60 分钟" },
  { id: 'end-of-track', label: "播完当前" },
];

const QUALITY_OPTIONS: Array<SelectOption<AudioQuality>> = [
  { id: 'standard', label: getQualityLabel('standard') },
  { id: 'high', label: getQualityLabel('high') },
  { id: 'lossless', label: getQualityLabel('lossless') },
];

const CACHE_LIMIT_OPTIONS: Array<{ id: string; bytes: number; label: MessageKey }> = [
  { id: '512mb', bytes: 512 * 1024 * 1024, label: '512 MB' },
  { id: '1gb', bytes: 1024 * 1024 * 1024, label: '1 GB' },
  { id: '2gb', bytes: 2 * 1024 * 1024 * 1024, label: '2 GB' },
  { id: '5gb', bytes: 5 * 1024 * 1024 * 1024, label: '5 GB' },
];

const LYRICS_LAYOUT_OPTIONS: Array<SelectOption<LyricsLayout>> = [
  { id: 'single', label: "单行" },
  { id: 'double', label: "双行" },
];

const LYRICS_ALIGN_OPTIONS_SINGLE: Array<SelectOption<LyricsAlign>> = [
  { id: 'left', label: "左对齐" },
  { id: 'center', label: "居中" },
  { id: 'right', label: "右对齐" },
];

const LYRICS_ALIGN_OPTIONS_DOUBLE: Array<SelectOption<LyricsAlign>> = [
  { id: 'left', label: "左对齐" },
  { id: 'center', label: "居中" },
  { id: 'right', label: "右对齐" },
  { id: 'staggered', label: "错行" },
];

const LYRICS_COLOR_IDS: Array<Exclude<LyricsColorPresetId, 'custom'>> = [
  'gold',
  'cyan',
  'sky',
  'rose',
  'white',
];

function SettingsSelect<T extends string>({
  options,
  value,
  onChange,
  ariaLabel,
}: {
  options: Array<SelectOption<T>>;
  value: T;
  onChange: (next: T) => void;
  ariaLabel: string;
}) {
  useLocale();
  const selected = options.find((o) => o.id === value);
  const currentLabel = selected ? translate(selected.label) : value;
  const items: CascadeMenuItem[] = options.map((opt) => ({
    id: opt.id,
    label: translate(opt.label),
    checked: opt.id === value,
    onSelect: () => onChange(opt.id),
  }));

  return (
    <CascadeMenu
      items={items}
      align="right"
      ariaLabel={ariaLabel}
      menuWidthClassName="min-w-[140px]"
      triggerClassName="inline-flex h-8 min-w-[112px] items-center justify-between gap-2 rounded-lg border border-ft-border bg-ft-surface px-3 text-ft-meta font-medium text-ft-primary transition-colors hover:bg-ft-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ft-focus"
      trigger={
        <>
          <span className="truncate">{currentLabel}</span>
          <ChevronDown className="h-3.5 w-3.5 shrink-0 text-ft-muted" />
        </>
      }
    />
  );
}

function matchLimitId(bytes: number): string {
  let closest = CACHE_LIMIT_OPTIONS[1];
  let bestDiff = Infinity;
  for (const opt of CACHE_LIMIT_OPTIONS) {
    const diff = Math.abs(opt.bytes - bytes);
    if (diff < bestDiff) {
      bestDiff = diff;
      closest = opt;
    }
  }
  return closest.id;
}

export function SettingsView() {
  const lastCrossfadeMsRef = useRef(5000);

  const user = useAuthStore((s) => s.user);
  const baseUrl = useAuthStore((s) => s.baseUrl);
  const logout = useAuthStore((s) => s.logout);

  const quality = usePlayerStore((s) => s.quality);
  const crossfadeMs = usePlayerStore((s) => s.crossfadeMs);
  const replayGainEnabled = usePlayerStore((s) => s.replayGainEnabled);
  const lyricsWindowVisible = usePlayerStore((s) => s.lyricsWindowVisible);
  const lyricsClickThrough = usePlayerStore((s) => s.lyricsClickThrough);
  const preferences = usePlayerStore((s) => s.preferences);

  const setQuality = usePlayerStore((s) => s.setQuality);
  const setCrossfade = usePlayerStore((s) => s.setCrossfade);
  const setReplayGain = usePlayerStore((s) => s.setReplayGain);
  const toggleLyricsWindow = usePlayerStore((s) => s.toggleLyricsWindow);
  const setLyricsClickThrough = usePlayerStore((s) => s.setLyricsClickThrough);
  const updatePreference = usePlayerStore((s) => s.updatePreference);
  const resetPlayer = usePlayerStore((s) => s.resetSessionState);

  const sources = useLibraryStore((s) => s.sources);
  const sourcesError = useLibraryStore((s) => s.sourcesError);
  const fetchSources = useLibraryStore((s) => s.fetchSources);
  const clearHistory = useLibraryStore((s) => s.clearHistory);
  const resetLibrary = useLibraryStore((s) => s.reset);
  const resetNav = useNavStore((s) => s.reset);
  const resetPlaylists = usePlaylistStore((s) => s.reset);

  const themeMode = useThemeStore((s) => s.mode);
  const setThemeMode = useThemeStore((s) => s.setMode);

  useLocale();
  const languageMode = useLanguageStore((s) => s.mode);
  const setLanguageMode = useLanguageStore((s) => s.setMode);
  const languageOptions: Array<SelectOption<UiLanguage>> = [
    { id: 'auto', label: '跟随系统' },
    { id: 'zh', label: LOCALE_NATIVE_NAMES.zh },
    { id: 'zh-Hant', label: LOCALE_NATIVE_NAMES['zh-Hant'] },
    { id: 'en', label: LOCALE_NATIVE_NAMES.en },
    { id: 'ja', label: LOCALE_NATIVE_NAMES.ja },
    { id: 'ko', label: LOCALE_NATIVE_NAMES.ko },
  ];

  const sleepMode = useSleepTimerStore((s) => s.mode);
  const sleepDurationMinutes = useSleepTimerStore((s) => s.durationMinutes);
  const sleepRemainingSec = useSleepTimerStore((s) => s.remainingSec);
  const startSleepDuration = useSleepTimerStore((s) => s.startDuration);
  const startSleepEndOfTrack = useSleepTimerStore((s) => s.startEndOfTrack);
  const cancelSleepTimer = useSleepTimerStore((s) => s.cancel);

  const lyricsFontSize = useLyricsSettingsStore((s) => s.fontSize);
  const lyricsAlign = useLyricsSettingsStore((s) => s.align);
  const lyricsLayout = useLyricsSettingsStore((s) => s.layout);
  const lyricsShowTranslation = useLyricsSettingsStore((s) => s.showTranslation);
  const lyricsColorPreset = useLyricsSettingsStore((s) => s.colorPreset);
  const lyricsActiveColor = useLyricsSettingsStore((s) => s.activeColor);
  const lyricsInactiveColor = useLyricsSettingsStore((s) => s.inactiveColor);
  const lyricsOpacity = useLyricsSettingsStore((s) => s.opacity);

  const setLyricsFontSize = useLyricsSettingsStore((s) => s.setFontSize);
  const setLyricsAlign = useLyricsSettingsStore((s) => s.setAlign);
  const setLyricsLayout = useLyricsSettingsStore((s) => s.setLayout);
  const setLyricsShowTranslation = useLyricsSettingsStore((s) => s.setShowTranslation);
  const setLyricsColorPreset = useLyricsSettingsStore((s) => s.setColorPreset);
  const setLyricsActiveColor = useLyricsSettingsStore((s) => s.setActiveColor);
  const setLyricsInactiveColor = useLyricsSettingsStore((s) => s.setInactiveColor);
  const resetLyricsDefaults = useLyricsSettingsStore((s) => s.resetDefaults);

  const previewStrokeStyle = {
    WebkitTextStroke: `2.2px ${LYRICS_PRIMARY_STROKE_COLOR}`,
    paintOrder: 'stroke fill' as const,
    textShadow: '0 1px 2px rgba(0, 0, 0, 0.2)',
  };
  const previewSecondaryStrokeStyle = {
    WebkitTextStroke: `1.5px ${LYRICS_SECONDARY_STROKE_COLOR}`,
    paintOrder: 'stroke fill' as const,
    textShadow: '0 1px 1.5px rgba(0, 0, 0, 0.16)',
  };
  const previewActiveFillStyle =
    lyricsColorPreset !== 'custom' && LYRICS_COLOR_PRESETS[lyricsColorPreset]?.activeGradient
      ? {
          backgroundImage: LYRICS_COLOR_PRESETS[lyricsColorPreset].activeGradient,
          WebkitBackgroundClip: 'text',
          backgroundClip: 'text',
          color: 'transparent',
          WebkitTextFillColor: 'transparent',
        }
      : { color: lyricsActiveColor };
  const previewAlignClass = (a: LyricsAlign) =>
    a === 'left' ? 'text-left' : a === 'right' ? 'text-right' : 'text-center';
  const previewShowNextLine = lyricsLayout === 'double' && !lyricsShowTranslation;
  const previewStaggered = previewShowNextLine && lyricsAlign === 'staggered';
  const previewResolvedAlign = previewAlignClass(lyricsAlign);
  const previewPrimaryAlign = previewStaggered ? 'text-left' : previewResolvedAlign;
  const previewNextAlign = previewStaggered ? 'text-right' : previewResolvedAlign;

  const [nativePrefs, setNativePrefs] = useState<NativePrefs>({
    closeToTray: true,
    autoHideFullscreen: true,
  });

  // Storage & audio cache state
  const [storageInfo, setStorageInfo] = useState<StorageInfo | null>(null);
  const [cacheClearing, setCacheClearing] = useState(false);

  // Secondary confirmation modals
  const [confirmClearHistoryOpen, setConfirmClearHistoryOpen] = useState(false);
  const [confirmClearCacheOpen, setConfirmClearCacheOpen] = useState(false);
  const [confirmLogoutOpen, setConfirmLogoutOpen] = useState(false);
  const [clearingHistory, setClearingHistory] = useState(false);

  const hasExternalSource = sources.some((s) => s.isExternal);
  const hasMultipleSources = sources.length >= 2;
  const showSourceBadges = useShowSourceBadges();

  const crossfadeEnabled = crossfadeMs > 0;
  if (crossfadeMs > 0) {
    lastCrossfadeMsRef.current = Math.min(12000, Math.max(1000, crossfadeMs));
  }
  const crossfadeSec = Math.max(1, Math.min(12, Math.round(crossfadeMs / 1000)));

  const refreshStorageInfo = useCallback(async () => {
    if (!isTauriRuntime()) return;
    try {
      const info = await appGetStorageInfo();
      setStorageInfo(info);
    } catch {
      try {
        const stats = await audioGetCacheStats();
        setStorageInfo((prev) => ({
          isPortable: prev?.isPortable ?? false,
          dataDir: prev?.dataDir ?? '',
          audioCacheBytes: stats.totalBytes,
          audioCacheLimitBytes: stats.limitBytes,
        }));
      } catch {
        // IPC not ready yet
      }
    }
  }, []);

  useEffect(() => {
    let active = true;
    let unlisten: (() => void) | null = null;

    void windowGetNativePrefs()
      .then((prefs) => {
        if (active) setNativePrefs(prefs);
      })
      .catch(() => {});

    void listenNativePrefsChanged((prefs) => {
      if (active) setNativePrefs(prefs);
    }).then((fn) => {
      if (active) unlisten = fn;
      else fn();
    });

    void refreshStorageInfo();

    return () => {
      active = false;
      unlisten?.();
    };
  }, [refreshStorageInfo]);

  const handleToggleCloseToTray = async () => {
    const next = !nativePrefs.closeToTray;
    setNativePrefs((prev) => ({ ...prev, closeToTray: next }));
    try {
      const updated = await windowSetCloseToTray({ enabled: next });
      setNativePrefs(updated);
    } catch {
      setNativePrefs((prev) => ({ ...prev, closeToTray: !next }));
    }
  };

  const handleToggleAutoHideFullscreen = async () => {
    const next = !nativePrefs.autoHideFullscreen;
    setNativePrefs((prev) => ({ ...prev, autoHideFullscreen: next }));
    try {
      const updated = await lyricsSetAutoHideFullscreen({ enabled: next });
      setNativePrefs(updated);
    } catch {
      setNativePrefs((prev) => ({ ...prev, autoHideFullscreen: !next }));
    }
  };

  const handleChangeCacheLimit = async (limitId: string) => {
    const target = CACHE_LIMIT_OPTIONS.find((o) => o.id === limitId);
    if (!target || !isTauriRuntime()) return;
    setStorageInfo((prev) =>
      prev ? { ...prev, audioCacheLimitBytes: target.bytes } : prev
    );
    try {
      const stats = await audioSetCacheLimit({ limitBytes: target.bytes });
      setStorageInfo((prev) =>
        prev
          ? {
              ...prev,
              audioCacheBytes: stats.totalBytes,
              audioCacheLimitBytes: stats.limitBytes,
            }
          : prev
      );
    } catch {
      await refreshStorageInfo();
    }
  };

  const handleClearAudioCache = async (): Promise<boolean> => {
    if (cacheClearing || !isTauriRuntime()) return false;
    setCacheClearing(true);
    try {
      const stats = await audioClearCache();
      setStorageInfo((prev) =>
        prev
          ? {
              ...prev,
              audioCacheBytes: stats.totalBytes,
              audioCacheLimitBytes: stats.limitBytes,
            }
          : prev
      );
      return true;
    } catch (err) {
      await refreshStorageInfo();
      toastError(err, "清空缓存失败");
      return false;
    } finally {
      setCacheClearing(false);
    }
  };

  const handleConfirmClearHistory = async () => {
    if (clearingHistory) return;
    setClearingHistory(true);
    try {
      await clearHistory('all');
      setConfirmClearHistoryOpen(false);
    } catch (err) {
      toastError(err, "清空收听历史失败");
    } finally {
      setClearingHistory(false);
    }
  };

  const handleLogout = async () => {
    resetPlayer();
    resetLibrary();
    resetNav();
    resetPlaylists();
    await logout();
  };

  const currentLimitId = matchLimitId(storageInfo?.audioCacheLimitBytes ?? 1024 * 1024 * 1024);
  const currentSleepValue =
    sleepMode === 'duration'
      ? sleepDurationMinutes === null
        ? '15'
        : String(sleepDurationMinutes)
      : sleepMode;

  return (
    <div className="flex-1 overflow-y-auto bg-ft-base px-8 py-7 text-ft-primary">
      <div className="mx-auto max-w-[680px] space-y-10 pb-16">
        <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
          
          {translate("设置")}
        </h1>

        {/* 1. 账号与资料 */}
        <section className="space-y-3">
          <h2 className="text-ft-meta font-semibold text-ft-muted">{translate("账号与资料")}</h2>
          <div className="flex items-center justify-between gap-4 border-t border-ft-border pt-4">
            <div className="min-w-0">
              <div className="text-ft-body font-semibold text-ft-primary">
                {user?.displayName || user?.username || translate("当前用户")}
              </div>
              <div className="mt-0.5 text-ft-meta text-ft-secondary">
                @{user?.username} · {user?.role === 'admin' ? translate("管理员") : translate("成员")}
              </div>
              {baseUrl && (
                <div className="mt-0.5 truncate text-ft-meta text-ft-muted">{baseUrl}</div>
              )}
            </div>
            <button
              type="button"
              onClick={() => setConfirmLogoutOpen(true)}
              className="flex shrink-0 items-center gap-1.5 rounded-full border border-ft-border-strong px-4 py-1.5 text-ft-nav text-ft-danger transition-colors hover:border-ft-danger hover:bg-ft-danger-bg"
            >
              <LogOut className="h-3.5 w-3.5" />
              <span>{translate("退出登录")}</span>
            </button>
          </div>
        </section>

        {/* 2. 播放与外观 */}
        <section className="space-y-2">
          <h2 className="text-ft-meta font-semibold text-ft-muted">{translate("播放与外观")}</h2>
          <div className="divide-y divide-ft-border border-t border-ft-border">
            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("外观主题")}</span>
              <SettingsSelect
                options={THEME_OPTIONS}
                value={themeMode}
                onChange={setThemeMode}
                ariaLabel={translate("外观主题")}
              />
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate('界面语言')}</span>
              <SettingsSelect
                options={languageOptions}
                value={languageMode}
                onChange={setLanguageMode}
                ariaLabel={translate('界面语言')}
              />
            </div>

            {hasExternalSource && (
              <div className="flex items-center justify-between gap-3 py-4">
                <span className="text-ft-body font-medium text-ft-primary">{translate("在线音源音质")}</span>
                <SettingsSelect
                  options={QUALITY_OPTIONS}
                  value={quality}
                  onChange={(q) => void setQuality(q)}
                  ariaLabel={translate("在线音源音质")}
                />
              </div>
            )}

            {hasMultipleSources && (
              <div className="flex items-center justify-between gap-3 py-4">
                <span className="text-ft-body font-medium text-ft-primary">{translate("显示音源标识")}</span>
                <ToggleSwitch
                  checked={showSourceBadges}
                  onChange={(next) => writeStoredShowSourceBadges(next)}
                  ariaLabel={translate("显示音源标识")}
                  size="sm"
                />
              </div>
            )}

            {sourcesError && (
              <ErrorState
                inline
                title={translate("音频源加载失败")}
                description={describeError(sourcesError, SOURCES_ERROR_KEY)}
                onRetry={() => void fetchSources()}
                className="my-3"
              />
            )}

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("音量均衡")}</span>
              <ToggleSwitch
                checked={replayGainEnabled}
                onChange={(next) => void setReplayGain(next)}
                ariaLabel={translate("音量均衡")}
                size="sm"
              />
            </div>

            {/* Crossfade: switch first, expandable 1-12s duration slider when enabled */}
            <div className="py-4">
              <div className="flex items-center justify-between gap-3">
                <span className="text-ft-body font-medium text-ft-primary">{translate("切歌淡入淡出")}</span>
                <ToggleSwitch
                  checked={crossfadeEnabled}
                  onChange={(next) => void setCrossfade(next ? lastCrossfadeMsRef.current : 0)}
                  ariaLabel={translate("切歌淡入淡出")}
                  size="sm"
                />
              </div>
              <div
                className={`grid transition-[grid-template-rows,opacity] duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                  crossfadeEnabled ? 'grid-rows-[1fr] opacity-100' : 'grid-rows-[0fr] opacity-0'
                }`}
              >
                <div className="overflow-hidden">
                  <div className="flex items-center justify-between gap-4 pt-3">
                    <span className="text-ft-nav text-ft-secondary">{translate("淡入淡出时长")}</span>
                    <div className="flex items-center gap-3">
                      <span className="w-10 text-right text-ft-meta tabular-nums text-ft-secondary">
                        {crossfadeEnabled ? translate("{p0} 秒", { p0: (crossfadeSec) }) : ''}
                      </span>
                      <input
                        type="range"
                        min={1000}
                        max={12000}
                        step={1000}
                        value={
                          crossfadeEnabled ? crossfadeSec * 1000 : lastCrossfadeMsRef.current
                        }
                        onChange={(e) => void setCrossfade(Number(e.target.value))}
                        disabled={!crossfadeEnabled}
                        aria-label={translate("淡入淡出时长")}
                        className="ft-slider w-40"
                      />
                    </div>
                  </div>
                </div>
              </div>
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <div>
                <div className="text-ft-body font-medium text-ft-primary">{translate("定时关闭")}</div>
                {sleepMode !== 'off' && (
                  <div className="text-ft-meta tabular-nums text-ft-muted">
                    {sleepMode === 'duration'
                      ? translate("剩余 {p0}", { p0: (formatSleepRemaining(sleepRemainingSec)) })
                      : translate("播完当前后暂停")}
                  </div>
                )}
              </div>
              <SettingsSelect
                options={SLEEP_TIMER_OPTIONS}
                value={currentSleepValue}
                onChange={(value) => {
                  if (value === 'off') {
                    cancelSleepTimer();
                  } else if (value === 'end-of-track') {
                    startSleepEndOfTrack();
                  } else {
                    startSleepDuration(Number(value));
                  }
                }}
                ariaLabel={translate("定时关闭")}
              />
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("歌词间奏呼吸点")}</span>
              <ToggleSwitch
                checked={preferences.showLyricInterludes}
                onChange={(next) => void updatePreference('showLyricInterludes', next)}
                ariaLabel={translate("歌词间奏呼吸点")}
                size="sm"
              />
            </div>
          </div>
        </section>

        {/* 2.5 桌面歌词与实时预览 */}
        <section id="settings-desktop-lyrics" className="scroll-mt-6 space-y-2">
          <div className="flex items-center justify-between">
            <h2 className="text-ft-meta font-semibold text-ft-muted">{translate("桌面歌词")}</h2>
            <button
              type="button"
              onClick={resetLyricsDefaults}
              className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-ft-meta text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
            >
              <RotateCcw className="h-3 w-3" />
              <span>{translate("重置")}</span>
            </button>
          </div>

          <div className="divide-y divide-ft-border border-t border-ft-border">
            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("桌面悬浮歌词")}</span>
              <ToggleSwitch
                checked={lyricsWindowVisible}
                onChange={(next) => void toggleLyricsWindow(next)}
                ariaLabel={translate("桌面悬浮歌词")}
                size="sm"
              />
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("锁定桌面歌词")}</span>
              <ToggleSwitch
                checked={lyricsClickThrough}
                onChange={(next) => void setLyricsClickThrough(next)}
                ariaLabel={translate("锁定桌面歌词")}
                size="sm"
              />
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("排版")}</span>
              <SettingsSelect
                options={LYRICS_LAYOUT_OPTIONS}
                value={lyricsLayout}
                onChange={setLyricsLayout}
                ariaLabel={translate("桌面歌词排版")}
              />
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("双语翻译")}</span>
              <ToggleSwitch
                checked={lyricsShowTranslation}
                onChange={setLyricsShowTranslation}
                ariaLabel={translate("桌面歌词双语翻译")}
                size="sm"
              />
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("对齐")}</span>
              <SettingsSelect
                options={
                  lyricsLayout === 'double'
                    ? LYRICS_ALIGN_OPTIONS_DOUBLE
                    : LYRICS_ALIGN_OPTIONS_SINGLE
                }
                value={lyricsAlign}
                onChange={setLyricsAlign}
                ariaLabel={translate("桌面歌词对齐")}
              />
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("字号")}</span>
              <div className="flex items-center gap-3">
                <span className="w-10 text-right text-ft-meta tabular-nums text-ft-secondary">
                  {lyricsFontSize}px
                </span>
                <input
                  type="range"
                  min={18}
                  max={52}
                  step={1}
                  value={lyricsFontSize}
                  onChange={(e) => setLyricsFontSize(Number(e.target.value))}
                  aria-label={translate("桌面歌词字号")}
                  className="ft-slider w-40"
                />
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("配色")}</span>
              <div className="flex flex-wrap items-center gap-2">
                {LYRICS_COLOR_IDS.map((id) => {
                  const p = LYRICS_COLOR_PRESETS[id];
                  const active = lyricsColorPreset === id;
                  return (
                    <button
                      key={id}
                      type="button"
                      onClick={() => setLyricsColorPreset(id)}
                      className={`inline-flex h-8 items-center gap-1.5 rounded-lg border px-2.5 text-ft-meta transition-colors ${
                        active
                          ? 'border-ft-primary bg-ft-active font-medium text-ft-primary'
                          : 'border-ft-border bg-ft-surface text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                      }`}
                    >
                      <span
                        className="h-3 w-3 shrink-0 rounded-full ring-1 ring-black/15"
                        style={{ background: p.swatch }}
                      />
                      <span>{translate(p.label)}</span>
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("自定义颜色")}</span>
              <div className="flex items-center gap-3">
                <label className="inline-flex h-8 cursor-pointer items-center gap-2 rounded-lg border border-ft-border bg-ft-surface px-2.5 text-ft-meta text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary">
                  <input
                    type="color"
                    value={lyricsActiveColor}
                    onChange={(e) => setLyricsActiveColor(e.target.value)}
                    aria-label={translate("已播放颜色")}
                    className="h-4 w-4 cursor-pointer rounded border-0 bg-transparent p-0"
                  />
                  <span>{translate("已播放")}</span>
                </label>
                <label className="inline-flex h-8 cursor-pointer items-center gap-2 rounded-lg border border-ft-border bg-ft-surface px-2.5 text-ft-meta text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary">
                  <input
                    type="color"
                    value={lyricsInactiveColor}
                    onChange={(e) => setLyricsInactiveColor(e.target.value)}
                    aria-label={translate("未播放颜色")}
                    className="h-4 w-4 cursor-pointer rounded border-0 bg-transparent p-0"
                  />
                  <span>{translate("未播放")}</span>
                </label>
              </div>
            </div>
          </div>

          {/* Live Preview Card */}
          <div className="pt-2">
            <div className="relative overflow-hidden rounded-xl border border-ft-border bg-gradient-to-br from-slate-700 via-zinc-800 to-stone-900 px-6 py-5 select-none">
              <div
                className="flex flex-col justify-center gap-1"
                style={{ opacity: lyricsOpacity }}
              >
                <div className={`w-full overflow-hidden px-1 py-1 ${previewPrimaryAlign}`}>
                  <span
                    className="relative inline-block whitespace-nowrap leading-tight tracking-normal"
                    style={{
                      fontFamily: LYRICS_FONT_FAMILY,
                      fontSize: `${Math.min(36, Math.max(18, lyricsFontSize))}px`,
                      fontWeight: 700,
                    }}
                  >
                    <span
                      style={{
                        color: lyricsInactiveColor,
                        ...previewStrokeStyle,
                      }}
                    >
                      
                      {translate("素胚勾勒出青花笔锋浓转淡")}
                    </span>
                    <span
                      aria-hidden="true"
                      className="pointer-events-none absolute inset-0"
                      style={{
                        ...previewActiveFillStyle,
                        clipPath: 'inset(-2px 45% -2px -2px)',
                      }}
                    >
                      
                      {translate("素胚勾勒出青花笔锋浓转淡")}
                    </span>
                  </span>
                </div>

                {lyricsShowTranslation && (
                  <div
                    className={`w-full truncate leading-snug tracking-normal opacity-[0.96] ${previewResolvedAlign}`}
                    style={{
                      fontFamily: LYRICS_FONT_FAMILY,
                      fontSize: `${Math.max(12, Math.round(Math.min(36, lyricsFontSize) * 0.52))}px`,
                      fontWeight: 600,
                      color: lyricsInactiveColor,
                      ...previewSecondaryStrokeStyle,
                    }}
                  >
                    {translate("素胚勾勒出青花笔锋浓转淡")}
                  </div>
                )}

                {previewShowNextLine && (
                  <div
                    className={`w-full truncate leading-tight tracking-normal opacity-[0.9] ${previewNextAlign}`}
                    style={{
                      fontFamily: LYRICS_FONT_FAMILY,
                      fontSize: `${Math.min(36, Math.max(18, lyricsFontSize))}px`,
                      fontWeight: 700,
                      color: lyricsInactiveColor,
                      ...previewStrokeStyle,
                    }}
                  >
                    
                    {translate("瓶身描绘的牡丹一如你初妆")}
                  </div>
                )}
              </div>
            </div>
          </div>
        </section>

        {/* 3. 系统与窗口 */}
        <section className="space-y-2">
          <h2 className="text-ft-meta font-semibold text-ft-muted">{translate("系统与窗口")}</h2>
          <div className="divide-y divide-ft-border border-t border-ft-border">
            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">
                
                {translate("关闭主窗口时最小化到系统托盘")}
              </span>
              <ToggleSwitch
                checked={nativePrefs.closeToTray}
                onChange={() => void handleToggleCloseToTray()}
                ariaLabel={translate("关闭主窗口时最小化到系统托盘")}
                size="sm"
              />
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">
                
                {translate("全屏 / 游戏时自动隐藏桌面歌词")}
              </span>
              <ToggleSwitch
                checked={nativePrefs.autoHideFullscreen}
                onChange={() => void handleToggleAutoHideFullscreen()}
                ariaLabel={translate("全屏或游戏时自动隐藏桌面歌词")}
                size="sm"
              />
            </div>

            <div className="py-4">
              <div className="mb-2 text-ft-nav font-medium text-ft-secondary">{translate("全局快捷键")}</div>
              <div className="divide-y divide-ft-border">
                <div className="flex items-center justify-between py-2.5">
                  <span className="text-ft-nav text-ft-primary">{translate("显示 / 隐藏桌面歌词")}</span>
                  <kbd className="rounded border border-ft-border-strong bg-ft-elevated px-1.5 py-0.5 font-sans text-ft-meta font-medium text-ft-primary">
                    Ctrl+Alt+D
                  </kbd>
                </div>
                <div className="flex items-center justify-between py-2.5">
                  <span className="text-ft-nav text-ft-primary">{translate("锁定 / 解锁歌词穿透")}</span>
                  <kbd className="rounded border border-ft-border-strong bg-ft-elevated px-1.5 py-0.5 font-sans text-ft-meta font-medium text-ft-primary">
                    Ctrl+Alt+L
                  </kbd>
                </div>
                <div className="flex items-center justify-between py-2.5">
                  <span className="text-ft-nav text-ft-primary">{translate("播放 / 暂停")}</span>
                  <kbd className="rounded border border-ft-border-strong bg-ft-elevated px-1.5 py-0.5 font-sans text-ft-meta font-medium text-ft-primary">
                    Ctrl+Alt+Space
                  </kbd>
                </div>
                <div className="flex items-center justify-between py-2.5">
                  <span className="text-ft-nav text-ft-primary">{translate("下一首")}</span>
                  <kbd className="rounded border border-ft-border-strong bg-ft-elevated px-1.5 py-0.5 font-sans text-ft-meta font-medium text-ft-primary">
                    Ctrl+Alt+→
                  </kbd>
                </div>
                <div className="flex items-center justify-between py-2.5">
                  <span className="text-ft-nav text-ft-primary">{translate("上一首")}</span>
                  <kbd className="rounded border border-ft-border-strong bg-ft-elevated px-1.5 py-0.5 font-sans text-ft-meta font-medium text-ft-primary">
                    Ctrl+Alt+←
                  </kbd>
                </div>
              </div>
            </div>
          </div>
        </section>

        {/* 4. 存储与缓存 */}
        <section className="space-y-2">
          <h2 className="text-ft-meta font-semibold text-ft-muted">{translate("存储与缓存")}</h2>
          <div className="divide-y divide-ft-border border-t border-ft-border">
            <div className="space-y-2 py-4">
              <div className="flex items-center justify-between gap-3">
                <span className="text-ft-body font-medium text-ft-primary">{translate("运行模式")}</span>
                <span className="text-ft-meta font-medium text-ft-secondary">
                  {storageInfo?.isPortable ? translate("便携模式") : translate("标准安装模式")}
                </span>
              </div>
              {storageInfo?.dataDir && (
                <div className="flex items-start justify-between gap-4 text-ft-meta">
                  <span className="shrink-0 text-ft-secondary">{translate("数据目录")}</span>
                  <span
                    className="break-all text-right font-mono text-ft-muted"
                    title={storageInfo.dataDir}
                  >
                    {storageInfo.dataDir}
                  </span>
                </div>
              )}
            </div>

            <div className="flex items-center justify-between gap-4 py-4">
              <div>
                <div className="text-ft-body font-medium text-ft-primary">{translate("本地音频缓存")}</div>
                <div className="mt-0.5 text-ft-meta tabular-nums text-ft-muted">
                  
                  {translate("已占用 {p0} / 上限 {p1}", {
                    p0: storageInfo ? formatFileSize(storageInfo.audioCacheBytes) : '0 B',
                    p1: storageInfo ? formatFileSize(storageInfo.audioCacheLimitBytes) : '1024.0 MB',
                  })}
                </div>
              </div>
              <button
                type="button"
                disabled={cacheClearing || !isTauriRuntime()}
                onClick={() => setConfirmClearCacheOpen(true)}
                className="flex shrink-0 items-center gap-1.5 rounded-full border border-ft-border-strong px-3.5 py-1.5 text-ft-nav text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-45"
              >
                {cacheClearing ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <Trash2 className="h-3.5 w-3.5" />
                )}
                <span>{translate("清空缓存")}</span>
              </button>
            </div>

            <div className="flex items-center justify-between gap-3 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("缓存空间上限")}</span>
              <SettingsSelect
                options={CACHE_LIMIT_OPTIONS.map((o) => ({ id: o.id, label: o.label }))}
                value={currentLimitId}
                onChange={(id) => void handleChangeCacheLimit(id)}
                ariaLabel={translate("音频缓存上限")}
              />
            </div>

            <div className="flex items-center justify-between gap-4 py-4">
              <span className="text-ft-body font-medium text-ft-primary">{translate("清空云端收听历史")}</span>
              <button
                type="button"
                onClick={() => setConfirmClearHistoryOpen(true)}
                className="flex shrink-0 items-center gap-1.5 rounded-full border border-ft-border-strong px-3.5 py-1.5 text-ft-nav text-ft-danger transition-colors hover:border-ft-danger hover:bg-ft-danger-bg"
              >
                <Trash2 className="h-3.5 w-3.5" />
                <span>{translate("清空历史")}</span>
              </button>
            </div>
          </div>
        </section>

        {/* 5. 关于 */}
        <section className="space-y-2">
          <h2 className="text-ft-meta font-semibold text-ft-muted">{translate("关于")}</h2>
          <div className="divide-y divide-ft-border border-t border-ft-border">
            <div className="flex items-center justify-between py-4 text-ft-body">
              <span className="text-ft-primary">FlareTune Desktop</span>
              <span className="tabular-nums text-ft-meta text-ft-muted">
                v{typeof __APP_VERSION__ === 'string' ? __APP_VERSION__ : '0.0.0'}
              </span>
            </div>

            {baseUrl && (
              <div className="flex items-center justify-between gap-4 py-4 text-ft-nav">
                <span className="text-ft-secondary">{translate("当前实例")}</span>
                <span className="truncate font-mono text-ft-meta text-ft-primary">{baseUrl}</span>
              </div>
            )}

            {user?.role === 'admin' && baseUrl && (
              <div className="py-4">
                <a
                  href={`${baseUrl.replace(/\/+$/, '')}/settings`}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="inline-flex items-center gap-1.5 text-ft-nav text-ft-secondary transition-colors hover:text-ft-primary hover:underline"
                >
                  <span>{translate("在网页端打开管理后台")}</span>
                  <ExternalLink className="h-3.5 w-3.5" />
                </a>
              </div>
            )}
          </div>
        </section>
      </div>

      {/* Confirmation Modals */}
      <ConfirmDialog
        open={confirmClearHistoryOpen}
        onClose={() => setConfirmClearHistoryOpen(false)}
        onConfirm={() => void handleConfirmClearHistory()}
        title={translate("确认清空云端收听历史？")}
        description={translate("这将永久清空同账号云端保存的所有最近播放歌曲、歌手与专辑记录，且无法恢复。")}
        confirmLabel={translate("确认清空")}
        danger
        busy={clearingHistory}
      />

      <ConfirmDialog
        open={confirmClearCacheOpen}
        onClose={() => setConfirmClearCacheOpen(false)}
        onConfirm={() => {
          setConfirmClearCacheOpen(false);
          void handleClearAudioCache().then((ok) => {
            if (ok) showToast('success', "已清空本地音频缓存");
          });
        }}
        title={translate("清空本地音频缓存？")}
        description={translate("将删除本机已缓存的在线音频文件，下次播放需要重新下载。收藏、歌单与账号数据不受影响。")}
        confirmLabel={translate("清空缓存")}
        danger
        busy={cacheClearing}
      />

      <ConfirmDialog
        open={confirmLogoutOpen}
        onClose={() => setConfirmLogoutOpen(false)}
        onConfirm={() => {
          setConfirmLogoutOpen(false);
          void handleLogout();
        }}
        title={translate("退出登录？")}
        description={translate("将停止当前播放并清除本机内存中的账号数据，重新登录后可恢复云端收藏与歌单。")}
        confirmLabel={translate("退出登录")}
        danger
      />
    </div>
  );
}
