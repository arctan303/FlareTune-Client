import { useCallback, useEffect, useState } from 'react';
import {
  ExternalLink,
  HardDrive,
  Info,
  Loader2,
  LogOut,
  Monitor,
  Sliders,
  Trash2,
  User,
} from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';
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
import { useAuthStore } from '../../stores/authStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { useThemeStore, type ThemeMode } from '../../stores/themeStore';
import type { AudioQuality, NativePrefs, SongClickAction, StorageInfo } from '../../types/ipc';
import { SlidingTabs } from '../common/SlidingTabs';

type SettingsSectionId = 'account' | 'playback' | 'window' | 'storage' | 'about';

const SECTION_NAV: Array<{ id: SettingsSectionId; label: string; icon: typeof User }> = [
  { id: 'account', label: '账号与资料', icon: User },
  { id: 'playback', label: '播放与外观', icon: Sliders },
  { id: 'window', label: '系统与窗口', icon: Monitor },
  { id: 'storage', label: '存储与缓存', icon: HardDrive },
  { id: 'about', label: '关于', icon: Info },
];

const THEME_OPTIONS: Array<{ id: ThemeMode; label: string }> = [
  { id: 'system', label: '跟随系统' },
  { id: 'light', label: '浅色' },
  { id: 'dark', label: '深色' },
];

const SONG_CLICK_OPTIONS: Array<{ id: SongClickAction; label: string }> = [
  { id: 'insert', label: '插入当前队列' },
  { id: 'replace', label: '替换整个队列' },
];

const QUALITY_OPTIONS: Array<{ id: AudioQuality; label: string }> = [
  { id: 'standard', label: getQualityLabel('standard') },
  { id: 'high', label: getQualityLabel('high') },
  { id: 'lossless', label: getQualityLabel('lossless') },
];

const CACHE_LIMIT_OPTIONS: Array<{ id: string; bytes: number; label: string }> = [
  { id: '512mb', bytes: 512 * 1024 * 1024, label: '512 MB' },
  { id: '1gb', bytes: 1024 * 1024 * 1024, label: '1 GB' },
  { id: '2gb', bytes: 2 * 1024 * 1024 * 1024, label: '2 GB' },
  { id: '5gb', bytes: 5 * 1024 * 1024 * 1024, label: '5 GB' },
];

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
  const [section, setSection] = useState<SettingsSectionId>('playback');

  const user = useAuthStore((s) => s.user);
  const baseUrl = useAuthStore((s) => s.baseUrl);
  const logout = useAuthStore((s) => s.logout);

  const quality = usePlayerStore((s) => s.quality);
  const crossfadeMs = usePlayerStore((s) => s.crossfadeMs);
  const replayGainEnabled = usePlayerStore((s) => s.replayGainEnabled);
  const lyricsWindowVisible = usePlayerStore((s) => s.lyricsWindowVisible);
  const preferences = usePlayerStore((s) => s.preferences);

  const setQuality = usePlayerStore((s) => s.setQuality);
  const setCrossfade = usePlayerStore((s) => s.setCrossfade);
  const setReplayGain = usePlayerStore((s) => s.setReplayGain);
  const toggleLyricsWindow = usePlayerStore((s) => s.toggleLyricsWindow);
  const updatePreference = usePlayerStore((s) => s.updatePreference);
  const resetPlayer = usePlayerStore((s) => s.resetSessionState);

  const sources = useLibraryStore((s) => s.sources);
  const clearHistory = useLibraryStore((s) => s.clearHistory);
  const resetLibrary = useLibraryStore((s) => s.reset);
  const resetNav = useNavStore((s) => s.reset);
  const resetPlaylists = usePlaylistStore((s) => s.reset);

  const themeMode = useThemeStore((s) => s.mode);
  const setThemeMode = useThemeStore((s) => s.setMode);

  const [nativePrefs, setNativePrefs] = useState<NativePrefs>({
    closeToTray: true,
    autoHideFullscreen: true,
  });

  // Storage & audio cache state
  const [storageInfo, setStorageInfo] = useState<StorageInfo | null>(null);
  const [cacheClearing, setCacheClearing] = useState(false);

  // Secondary confirmation modal for clearing cloud history
  const [confirmClearHistoryOpen, setConfirmClearHistoryOpen] = useState(false);
  const [clearingHistory, setClearingHistory] = useState(false);
  const clearHistoryPresence = usePresence(confirmClearHistoryOpen, 145);

  const hasExternalSource = sources.some((s) => s.id !== 'local' && s.id !== 'r2');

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

  const handleClearAudioCache = async () => {
    if (cacheClearing || !isTauriRuntime()) return;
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
    } catch {
      await refreshStorageInfo();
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

  return (
    <div className="flex flex-1 overflow-hidden bg-ft-base text-ft-primary">
      {/* Left Navigation Column (flat split layout, no nested gray cards) */}
      <aside className="w-52 shrink-0 border-r border-ft-border px-3 py-6">
        <h1 className="mb-4 px-3 font-display text-ft-page font-bold tracking-tight text-ft-primary">
          设置
        </h1>
        <nav className="space-y-0.5" aria-label="设置分类">
          {SECTION_NAV.map((item) => {
            const Icon = item.icon;
            const active = section === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setSection(item.id)}
                className={`flex w-full items-center gap-2.5 rounded-lg px-3 py-2 text-ft-nav transition-colors ${
                  active
                    ? 'bg-ft-active font-semibold text-ft-primary'
                    : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                }`}
              >
                <Icon className="h-4 w-4 shrink-0" />
                <span className="truncate">{item.label}</span>
              </button>
            );
          })}
        </nav>
      </aside>

      {/* Right Flat Content Area */}
      <div className="flex-1 overflow-y-auto px-8 py-7">
        <div className="mx-auto max-w-2xl space-y-6 pb-12">
          {section === 'account' && (
            <div className="space-y-6">
              <h2 className="font-display text-ft-section font-semibold text-ft-primary">
                账号与资料
              </h2>

              <div className="flex items-center justify-between gap-4 border-b border-ft-border pb-5">
                <div className="min-w-0">
                  <div className="text-ft-body font-semibold text-ft-primary">
                    {user?.displayName || user?.username || '当前用户'}
                  </div>
                  <div className="mt-1 text-ft-meta text-ft-secondary">
                    @{user?.username} · {user?.role === 'admin' ? '管理员' : '成员'}
                  </div>
                  <div className="mt-0.5 truncate text-ft-meta text-ft-muted">{baseUrl}</div>
                </div>
                <button
                  type="button"
                  onClick={() => void handleLogout()}
                  className="flex shrink-0 items-center gap-1.5 rounded-full border border-ft-border-strong px-4 py-1.5 text-ft-nav text-rose-500 transition-colors hover:border-rose-500/40 hover:bg-rose-500/12"
                >
                  <LogOut className="h-3.5 w-3.5" />
                  <span>退出登录</span>
                </button>
              </div>
            </div>
          )}

          {section === 'playback' && (
            <div className="space-y-6">
              <h2 className="font-display text-ft-section font-semibold text-ft-primary">
                播放与外观
              </h2>

              {/* Theme Mode */}
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-ft-border pb-5">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">外观主题</div>
                  <div className="text-ft-meta text-ft-muted">
                    跟随 Windows 系统深浅色并同步 Mica 窗口材质
                  </div>
                </div>
                <SlidingTabs<ThemeMode>
                  items={THEME_OPTIONS}
                  value={themeMode}
                  onChange={setThemeMode}
                  ariaLabel="外观主题"
                  className="flex rounded-lg bg-ft-elevated p-0.5"
                  indicatorClassName="rounded-md bg-ft-accent"
                  tabClassName="rounded-md px-3 py-1 text-ft-meta font-medium"
                  activeTabClassName="text-ft-accent-fg"
                  inactiveTabClassName="text-ft-secondary hover:text-ft-primary"
                />
              </div>

              {/* Song click action */}
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-ft-border pb-5">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">
                    点击单曲时的队列行为
                  </div>
                  <div className="text-ft-meta text-ft-muted">与同账号全端同步的收听偏好</div>
                </div>
                <SlidingTabs<SongClickAction>
                  items={SONG_CLICK_OPTIONS}
                  value={preferences.songClickAction}
                  onChange={(val) => void updatePreference('songClickAction', val)}
                  ariaLabel="点击单曲时的队列行为"
                  className="flex rounded-lg bg-ft-elevated p-0.5"
                  indicatorClassName="rounded-md bg-ft-accent"
                  tabClassName="rounded-md px-3 py-1 text-ft-meta font-medium"
                  activeTabClassName="text-ft-accent-fg"
                  inactiveTabClassName="text-ft-secondary hover:text-ft-primary"
                />
              </div>

              {/* Streaming Quality (shown when external sources are enabled) */}
              {hasExternalSource && (
                <div className="flex flex-wrap items-center justify-between gap-3 border-b border-ft-border pb-5">
                  <div>
                    <div className="text-ft-body font-medium text-ft-primary">在线音源音质</div>
                    <div className="text-ft-meta text-ft-muted">
                      仅影响外部音源，切换后将在下一首生效
                    </div>
                  </div>
                  <SlidingTabs<AudioQuality>
                    items={QUALITY_OPTIONS}
                    value={quality}
                    onChange={(q) => void setQuality(q)}
                    ariaLabel="在线音源音质"
                    className="flex rounded-lg bg-ft-elevated p-0.5"
                    indicatorClassName="rounded-md bg-ft-accent"
                    tabClassName="rounded-md px-3 py-1 text-ft-meta font-medium"
                    activeTabClassName="text-ft-accent-fg"
                    inactiveTabClassName="text-ft-secondary hover:text-ft-primary"
                  />
                </div>
              )}

              {/* ReplayGain */}
              <div className="flex items-center justify-between gap-3 border-b border-ft-border pb-5">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">
                    音量均衡 (ReplayGain)
                  </div>
                  <div className="text-ft-meta text-ft-muted">自动平衡不同曲目间的响度差异</div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={replayGainEnabled}
                  onClick={() => void setReplayGain(!replayGainEnabled)}
                  className={`relative h-5 w-9 shrink-0 rounded-full transition-colors ${
                    replayGainEnabled ? 'bg-ft-accent' : 'bg-ft-track'
                  }`}
                >
                  <span
                    className={`block h-3.5 w-3.5 rounded-full transition-transform ${
                      replayGainEnabled
                        ? 'translate-x-[18px] bg-ft-accent-fg'
                        : 'translate-x-[3px] bg-ft-surface'
                    }`}
                  />
                </button>
              </div>

              {/* Crossfade */}
              <div className="flex flex-wrap items-center justify-between gap-3 border-b border-ft-border pb-5">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">切歌淡入淡出</div>
                  <div className="text-ft-meta tabular-nums text-ft-muted">
                    当前：{(crossfadeMs / 1000).toFixed(1)} 秒
                  </div>
                </div>
                <input
                  type="range"
                  min={0}
                  max={12000}
                  step={500}
                  value={crossfadeMs}
                  onChange={(e) => void setCrossfade(Number(e.target.value))}
                  aria-label="淡入淡出时长"
                  className="ft-slider w-40"
                />
              </div>

              {/* Lyric Interludes */}
              <div className="flex items-center justify-between gap-3 border-b border-ft-border pb-5">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">歌词间奏呼吸点</div>
                  <div className="text-ft-meta text-ft-muted">在长间奏段落显示节奏呼吸提示</div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={preferences.showLyricInterludes}
                  onClick={() =>
                    void updatePreference('showLyricInterludes', !preferences.showLyricInterludes)
                  }
                  className={`relative h-5 w-9 shrink-0 rounded-full transition-colors ${
                    preferences.showLyricInterludes ? 'bg-ft-accent' : 'bg-ft-track'
                  }`}
                >
                  <span
                    className={`block h-3.5 w-3.5 rounded-full transition-transform ${
                      preferences.showLyricInterludes
                        ? 'translate-x-[18px] bg-ft-accent-fg'
                        : 'translate-x-[3px] bg-ft-surface'
                    }`}
                  />
                </button>
              </div>

              {/* Desktop Lyrics */}
              <div className="flex items-center justify-between gap-3">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">桌面悬浮歌词</div>
                  <div className="text-ft-meta text-ft-muted">
                    独立置顶窗口显示实时逐字/逐行歌词
                  </div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={lyricsWindowVisible}
                  onClick={() => void toggleLyricsWindow(!lyricsWindowVisible)}
                  className={`relative h-5 w-9 shrink-0 rounded-full transition-colors ${
                    lyricsWindowVisible ? 'bg-ft-accent' : 'bg-ft-track'
                  }`}
                >
                  <span
                    className={`block h-3.5 w-3.5 rounded-full transition-transform ${
                      lyricsWindowVisible
                        ? 'translate-x-[18px] bg-ft-accent-fg'
                        : 'translate-x-[3px] bg-ft-surface'
                    }`}
                  />
                </button>
              </div>
            </div>
          )}

          {section === 'window' && (
            <div className="space-y-6">
              <h2 className="font-display text-ft-section font-semibold text-ft-primary">
                系统与窗口
              </h2>

              <div className="flex items-center justify-between gap-3 border-b border-ft-border pb-5">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">
                    关闭主窗口时最小化到系统托盘
                  </div>
                  <div className="text-ft-meta text-ft-muted">
                    点击关闭按钮时保留后台播放，可在托盘菜单中随时退出
                  </div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={nativePrefs.closeToTray}
                  onClick={() => void handleToggleCloseToTray()}
                  className={`relative h-5 w-9 shrink-0 rounded-full transition-colors ${
                    nativePrefs.closeToTray ? 'bg-ft-accent' : 'bg-ft-track'
                  }`}
                >
                  <span
                    className={`block h-3.5 w-3.5 rounded-full transition-transform ${
                      nativePrefs.closeToTray
                        ? 'translate-x-[18px] bg-ft-accent-fg'
                        : 'translate-x-[3px] bg-ft-surface'
                    }`}
                  />
                </button>
              </div>

              <div className="flex items-center justify-between gap-3 border-b border-ft-border pb-5">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">
                    全屏 / 游戏时自动隐藏桌面歌词
                  </div>
                  <div className="text-ft-meta text-ft-muted">
                    检测到全屏游戏、视频或演示模式时自动避让，退出后恢复显示
                  </div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={nativePrefs.autoHideFullscreen}
                  onClick={() => void handleToggleAutoHideFullscreen()}
                  className={`relative h-5 w-9 shrink-0 rounded-full transition-colors ${
                    nativePrefs.autoHideFullscreen ? 'bg-ft-accent' : 'bg-ft-track'
                  }`}
                >
                  <span
                    className={`block h-3.5 w-3.5 rounded-full transition-transform ${
                      nativePrefs.autoHideFullscreen
                        ? 'translate-x-[18px] bg-ft-accent-fg'
                        : 'translate-x-[3px] bg-ft-surface'
                    }`}
                  />
                </button>
              </div>

              <div className="space-y-3">
                <div className="text-ft-nav font-medium text-ft-secondary">全局快捷键</div>
                <div className="grid gap-2.5 sm:grid-cols-2">
                  <div className="flex items-center justify-between rounded-xl border border-ft-border bg-ft-surface px-3.5 py-2.5">
                    <span className="text-ft-nav text-ft-primary">显示 / 隐藏桌面歌词</span>
                    <kbd className="rounded border border-ft-border-strong bg-ft-elevated px-1.5 py-0.5 font-sans text-ft-meta font-medium text-ft-primary">
                      Ctrl+Alt+D
                    </kbd>
                  </div>
                  <div className="flex items-center justify-between rounded-xl border border-ft-border bg-ft-surface px-3.5 py-2.5">
                    <span className="text-ft-nav text-ft-primary">锁定 / 解锁歌词穿透</span>
                    <kbd className="rounded border border-ft-border-strong bg-ft-elevated px-1.5 py-0.5 font-sans text-ft-meta font-medium text-ft-primary">
                      Ctrl+Alt+L
                    </kbd>
                  </div>
                </div>
              </div>
            </div>
          )}

          {section === 'storage' && (
            <div className="space-y-6">
              <h2 className="font-display text-ft-section font-semibold text-ft-primary">
                存储与缓存
              </h2>

              {/* Runtime Storage Mode & Directory */}
              <div className="space-y-2 border-b border-ft-border pb-5">
                <div className="flex items-center justify-between gap-3">
                  <span className="text-ft-body font-medium text-ft-primary">运行模式</span>
                  <span className="rounded-full bg-ft-elevated px-2.5 py-0.5 text-ft-meta font-medium text-ft-primary">
                    {storageInfo?.isPortable ? '便携模式 (Portable)' : '标准安装模式'}
                  </span>
                </div>
                {storageInfo?.dataDir && (
                  <div className="flex items-start justify-between gap-4 text-ft-meta">
                    <span className="shrink-0 text-ft-secondary">数据目录</span>
                    <span
                      className="break-all text-right font-mono text-ft-muted"
                      title={storageInfo.dataDir}
                    >
                      {storageInfo.dataDir}
                    </span>
                  </div>
                )}
              </div>

              {/* Local Audio LRU Cache */}
              <div className="space-y-4 border-b border-ft-border pb-5">
                <div className="flex items-center justify-between gap-4">
                  <div>
                    <div className="text-ft-body font-medium text-ft-primary">本地音频缓存</div>
                    <div className="mt-0.5 text-ft-meta tabular-nums text-ft-muted">
                      已占用{' '}
                      {storageInfo ? formatFileSize(storageInfo.audioCacheBytes) : '0 B'} / 上限{' '}
                      {storageInfo
                        ? formatFileSize(storageInfo.audioCacheLimitBytes)
                        : '1024.0 MB'}
                    </div>
                  </div>
                  <button
                    type="button"
                    disabled={cacheClearing || !isTauriRuntime()}
                    onClick={() => void handleClearAudioCache()}
                    className="flex shrink-0 items-center gap-1.5 rounded-full border border-ft-border-strong px-3.5 py-1.5 text-ft-nav text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-45"
                  >
                    {cacheClearing ? (
                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <Trash2 className="h-3.5 w-3.5" />
                    )}
                    <span>清空缓存</span>
                  </button>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div className="text-ft-nav text-ft-secondary">缓存空间上限</div>
                  <SlidingTabs<string>
                    items={CACHE_LIMIT_OPTIONS.map((o) => ({ id: o.id, label: o.label }))}
                    value={currentLimitId}
                    onChange={(id) => void handleChangeCacheLimit(id)}
                    ariaLabel="音频缓存上限"
                    className="flex rounded-lg bg-ft-elevated p-0.5"
                    indicatorClassName="rounded-md bg-ft-accent"
                    tabClassName="rounded-md px-3 py-1 text-ft-meta font-medium"
                    activeTabClassName="text-ft-accent-fg"
                    inactiveTabClassName="text-ft-secondary hover:text-ft-primary"
                  />
                </div>
              </div>

              {/* Clear Cloud Listening History (with mandatory secondary confirmation) */}
              <div className="flex items-center justify-between gap-4">
                <div>
                  <div className="text-ft-body font-medium text-ft-primary">清空云端收听历史</div>
                  <div className="text-ft-meta text-ft-muted">
                    永久清除「继续收听」及同账号云端收听记录
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => setConfirmClearHistoryOpen(true)}
                  className="flex shrink-0 items-center gap-1.5 rounded-full border border-ft-border-strong px-3.5 py-1.5 text-ft-nav text-rose-500 transition-colors hover:border-rose-500/40 hover:bg-rose-500/12"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                  <span>清空历史</span>
                </button>
              </div>
            </div>
          )}

          {section === 'about' && (
            <div className="space-y-6">
              <h2 className="font-display text-ft-section font-semibold text-ft-primary">关于</h2>

              <div className="flex items-center justify-between border-b border-ft-border pb-4 text-ft-body">
                <span className="text-ft-primary">FlareTune Desktop (Windows)</span>
                <span className="tabular-nums text-ft-meta text-ft-muted">v0.1.0</span>
              </div>

              {baseUrl && (
                <div className="flex items-center justify-between border-b border-ft-border pb-4 text-ft-nav">
                  <span className="text-ft-secondary">当前实例</span>
                  <span className="truncate font-mono text-ft-meta text-ft-primary">{baseUrl}</span>
                </div>
              )}

              {user?.role === 'admin' && baseUrl && (
                <div>
                  <a
                    href={`${baseUrl.replace(/\/+$/, '')}/settings`}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="inline-flex items-center gap-1.5 text-ft-nav text-ft-secondary transition-colors hover:text-ft-primary hover:underline"
                  >
                    <span>在网页端打开管理后台</span>
                    <ExternalLink className="h-3.5 w-3.5" />
                  </a>
                </div>
              )}
            </div>
          )}
        </div>
      </div>

      {/* Clear Cloud History Confirmation Modal (Cancel left, Danger Confirm right) */}
      {clearHistoryPresence.mounted && (
        <div
          className={`fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm ${
            clearHistoryPresence.exiting
              ? 'ft-backdrop-exit pointer-events-none'
              : 'ft-backdrop-enter'
          }`}
          onClick={() => !clearingHistory && setConfirmClearHistoryOpen(false)}
        >
          <div
            role="dialog"
            aria-modal="true"
            aria-label="确认清空云端收听历史"
            onClick={(e) => e.stopPropagation()}
            className={`w-full max-w-sm rounded-2xl border border-ft-border-strong bg-ft-popover p-5 shadow-ft-popover backdrop-blur-xl ${
              clearHistoryPresence.exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
            }`}
          >
            <h3 className="text-ft-body font-semibold text-ft-primary">确认清空云端收听历史？</h3>
            <p className="mt-2 text-ft-nav leading-relaxed text-ft-secondary">
              这将永久清空同账号云端保存的所有最近播放歌曲、歌手与专辑记录，且无法恢复。
            </p>
            <div className="mt-5 flex items-center justify-end gap-2">
              <button
                type="button"
                disabled={clearingHistory}
                onClick={() => setConfirmClearHistoryOpen(false)}
                className="rounded-full border border-ft-border-strong px-4 py-1.5 text-ft-nav text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-50"
              >
                取消
              </button>
              <button
                type="button"
                disabled={clearingHistory}
                onClick={() => void handleConfirmClearHistory()}
                className="flex items-center gap-1.5 rounded-full bg-rose-600 px-4 py-1.5 text-ft-nav font-medium text-white transition-colors hover:bg-rose-500 disabled:opacity-50"
              >
                {clearingHistory && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                <span>确认清空</span>
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
