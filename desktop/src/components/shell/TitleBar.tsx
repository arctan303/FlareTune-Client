import { useT } from '../../i18n';
import { FormEvent, useEffect, useRef, useState } from 'react';
import {
  ArrowLeft,
  ArrowRight,
  ChevronDown,
  ExternalLink,
  Loader2,
  LogOut,
  Minimize2,
  Minus,
  Monitor,
  Moon,
  PictureInPicture2,
  RefreshCw,
  RotateCw,
  Search,
  Settings,
  Square,
  Sun,
  X,
} from 'lucide-react';
import {
  miniWindowToggle,
  windowClose,
  windowMinimize,
  windowToggleMaximize,
} from '../../lib/ipc';
import { resolveMediaUrl } from '../../lib/media';
import { runGlobalRefresh } from '../../lib/refreshCoordinator';
import { isTypingShortcutTarget } from '../../core/shortcuts';
import { useWindowMaximized } from '../../hooks/useWindowMaximized';
import { useAuthStore } from '../../stores/authStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { useThemeStore, type ThemeMode } from '../../stores/themeStore';
import { usePresence } from '../../hooks/usePresence';
import { ConfirmDialog } from '../common/Modal';

function formatInstanceHost(baseUrl: string): string {
  try {
    const parsed = new URL(baseUrl);
    return parsed.host || baseUrl;
  } catch {
    return baseUrl.replace(/^https?:\/\//, '').replace(/\/+$/, '');
  }
}

export function TitleBar() {
  const translate = useT();
  const [maximized, setMaximized] = useWindowMaximized();
  const [accountOpen, setAccountOpen] = useState(false);
  const [logoutConfirmOpen, setLogoutConfirmOpen] = useState(false);
  const [searchFocused, setSearchFocused] = useState(false);
  const [avatarFailed, setAvatarFailed] = useState(false);
  const accountPresence = usePresence(accountOpen, 130);

  const searchInputRef = useRef<HTMLInputElement | null>(null);
  const accountMenuRef = useRef<HTMLDivElement | null>(null);

  const authenticated = useAuthStore((s) => s.authenticated);
  const user = useAuthStore((s) => s.user);
  const baseUrl = useAuthStore((s) => s.baseUrl);
  const logout = useAuthStore((s) => s.logout);

  const route = useNavStore((s) => s.route);
  const canGoBack = useNavStore((s) => s.canGoBack);
  const canGoForward = useNavStore((s) => s.canGoForward);
  const goBack = useNavStore((s) => s.goBack);
  const goForward = useNavStore((s) => s.goForward);
  const triggerRefresh = useNavStore((s) => s.triggerRefresh);
  const globalRefreshing = useNavStore((s) => s.globalRefreshing);
  const setPrimaryTab = useNavStore((s) => s.setPrimaryTab);
  const resetNav = useNavStore((s) => s.reset);

  const query = useLibraryStore((s) => s.query);
  const activeQuery = useLibraryStore((s) => s.activeQuery);
  const searchLoading = useLibraryStore((s) => s.searchLoading);
  const randomLoading = useLibraryStore((s) => s.randomLoading);
  const historyLoading = useLibraryStore((s) => s.historyLoading);
  const playStatsLoading = useLibraryStore((s) => s.playStatsLoading);
  const artistsLoading = useLibraryStore((s) => s.artistsLoading);
  const albumsLoading = useLibraryStore((s) => s.albumsLoading);
  const tracksLoading = useLibraryStore((s) => s.loading);
  const setQuery = useLibraryStore((s) => s.setQuery);
  const runSearch = useLibraryStore((s) => s.runSearch);
  const clearSearch = useLibraryStore((s) => s.clearSearch);
  const resetLibrary = useLibraryStore((s) => s.reset);

  const resetPlayer = usePlayerStore((s) => s.resetSessionState);
  const playlistLoading = usePlaylistStore((s) => s.loading);
  const resetPlaylists = usePlaylistStore((s) => s.reset);
  const themeMode = useThemeStore((s) => s.mode);
  const cycleThemeMode = useThemeStore((s) => s.cycleMode);

  const isRouteLoading =
    route.kind === 'search'
      ? searchLoading
      : route.kind === 'home'
        ? randomLoading || historyLoading || tracksLoading
        : route.kind === 'discover'
          ? artistsLoading || albumsLoading || tracksLoading
          : route.kind === 'library'
            ? playlistLoading
            : route.kind === 'history'
              ? historyLoading || playStatsLoading
              : false;
  const isRefreshing = isRouteLoading;

  const THEME_LABEL: Record<ThemeMode, string> = {
    system: translate("跟随系统"),
    light: translate("浅色"),
    dark: translate("深色"),
  };
  const ThemeIcon = themeMode === 'light' ? Sun : themeMode === 'dark' ? Moon : Monitor;

  // Global keyboard shortcuts: Ctrl+K (focus search), Alt+Left / Alt+Right (history back/forward)
  useEffect(() => {
    if (!authenticated) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (document.querySelector('[data-ft-modal="true"]')) return;
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        searchInputRef.current?.focus();
        searchInputRef.current?.select();
        return;
      }
      const typing = isTypingShortcutTarget(e.target);
      if (
        !typing &&
        e.key === '/' &&
        !e.ctrlKey &&
        !e.metaKey &&
        !e.altKey &&
        !e.shiftKey
      ) {
        e.preventDefault();
        searchInputRef.current?.focus();
        searchInputRef.current?.select();
        return;
      }
      if (!typing && e.altKey && !e.ctrlKey && !e.metaKey && !e.shiftKey) {
        if (e.key === 'ArrowLeft') {
          e.preventDefault();
          goBack();
        } else if (e.key === 'ArrowRight') {
          e.preventDefault();
          goForward();
        }
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [authenticated, goBack, goForward]);

  // Close account popover on outside click or Escape
  useEffect(() => {
    if (!accountOpen) return;
    const handleMouseDown = (e: MouseEvent) => {
      if (accountMenuRef.current && !accountMenuRef.current.contains(e.target as Node)) {
        setAccountOpen(false);
      }
    };
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setAccountOpen(false);
    };
    window.addEventListener('mousedown', handleMouseDown);
    window.addEventListener('keydown', handleKeyDown);
    return () => {
      window.removeEventListener('mousedown', handleMouseDown);
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, [accountOpen]);

  const handleToggleMaximize = async () => {
    const next = await windowToggleMaximize();
    setMaximized(next);
  };

  const handleRefresh = () => {
    // Trigger the active view's real reload; the spinner reflects actual store loading
    // state (`isRefreshing`) instead of a fabricated fixed-duration animation.
    triggerRefresh();
  };

  const handleSearchSubmit = (e: FormEvent) => {
    e.preventDefault();
    const trimmed = query.trim();
    if (!trimmed) {
      clearSearch();
      return;
    }
    setPrimaryTab('search');
    void runSearch(trimmed);
  };

  const handleLogoutAndReturnToLogin = async () => {
    setLogoutConfirmOpen(false);
    resetPlayer();
    resetLibrary();
    resetNav();
    resetPlaylists();
    await logout();
  };

  const accountName = user?.displayName || user?.username || translate("已登录账号");
  const accountInitial = accountName.slice(0, 1).toUpperCase();
  const avatarUrl = resolveMediaUrl(user?.avatarUrl);
  const showAvatarImg = Boolean(avatarUrl) && !avatarFailed;
  const instanceHost = baseUrl ? formatInstanceHost(baseUrl) : translate("未连接实例");
  const isSettingsActive = route.kind === 'settings';

  useEffect(() => {
    setAvatarFailed(false);
  }, [avatarUrl]);

  return (
    <header
      className={`relative z-40 flex h-14 shrink-0 items-center pl-5 pr-0 transition-colors duration-200 ${
        authenticated ? 'bg-ft-base' : 'bg-transparent'
      }`}
    >
      {/* Left: Minimal Brand when unauthenticated, or History Navigation aligned with content when authenticated */}
      <div className="flex h-full shrink-0 items-center gap-2">
        {!authenticated ? (
          <div data-tauri-drag-region className="h-full w-12 select-none" />
        ) : (
          <div className="flex items-center gap-1">
            <button
              type="button"
              onClick={goBack}
              disabled={!canGoBack}
              title={translate("后退 (Alt+←)")}
              aria-label={translate("后退")}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.95] disabled:cursor-not-allowed disabled:opacity-30 disabled:hover:bg-transparent disabled:hover:text-ft-secondary"
            >
              <ArrowLeft className="h-[17px] w-[17px]" strokeWidth={2.15} />
            </button>
            <button
              type="button"
              onClick={goForward}
              disabled={!canGoForward}
              title={translate("前进 (Alt+→)")}
              aria-label={translate("前进")}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.95] disabled:cursor-not-allowed disabled:opacity-30 disabled:hover:bg-transparent disabled:hover:text-ft-secondary"
            >
              <ArrowRight className="h-[17px] w-[17px]" strokeWidth={2.15} />
            </button>
            <button
              type="button"
              onClick={handleRefresh}
              title={translate("刷新当前页")}
              aria-label={translate("刷新当前页")}
              className={`flex h-8 w-8 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.95] ${
                isRefreshing
                  ? 'bg-ft-hover text-ft-primary'
                  : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
              }`}
            >
              <RotateCw
                className={`h-[17px] w-[17px] ${isRefreshing ? 'animate-spin' : ''}`}
                strokeWidth={2.15}
              />
            </button>
          </div>
        )}
      </div>

      {/* Center-Left Golden C-Position: Persistent Global Search Bar (single input entry, no decorative left magnifier) */}
      {authenticated && (
        <form
          onSubmit={handleSearchSubmit}
          className="ml-3 flex w-full max-w-[360px] items-center"
        >
          <div className="relative flex w-full items-center rounded-full border border-ft-border bg-ft-input pl-3.5 pr-1 transition-all duration-150 focus-within:border-ft-border-strong focus-within:bg-ft-input-focus">
            <input
              ref={searchInputRef}
              type="text"
              value={query}
              onFocus={() => {
                setSearchFocused(true);
                if (route.kind !== 'search') {
                  setPrimaryTab('search');
                }
              }}
              onBlur={() => setSearchFocused(false)}
              onChange={(e) => {
                setQuery(e.target.value);
                if (route.kind !== 'search') {
                  setPrimaryTab('search');
                }
              }}
              placeholder={translate("搜索歌曲、歌手、专辑")}
              aria-label={translate("全局搜索")}
              className="h-8 min-w-0 flex-1 bg-transparent text-ft-nav text-ft-primary placeholder-ft-muted outline-none"
            />
            {query || activeQuery ? (
              <button
                type="button"
                onClick={() => {
                  clearSearch();
                  searchInputRef.current?.focus();
                }}
                aria-label={translate("清空搜索")}
                title={translate("清空搜索")}
                className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <X className="h-3.5 w-3.5" />
              </button>
            ) : (
              !searchFocused && (
                <kbd className="pointer-events-none mr-1 shrink-0 rounded border border-ft-border bg-ft-input px-1.5 py-0.5 font-sans text-[11px] leading-none text-ft-muted">
                  Ctrl+K
                </kbd>
              )
            )}
            <button
              type="submit"
              disabled={searchLoading || !query.trim()}
              aria-label={translate("搜索")}
              title={translate("搜索")}
              className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-40 disabled:hover:bg-transparent"
            >
              {searchLoading ? (
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
              ) : (
                <Search className="h-3.5 w-3.5" />
              )}
            </button>
          </div>
        </form>
      )}

      {/* Draggable flexible spacer */}
      <div
        data-tauri-drag-region
        className="h-full min-w-[24px] flex-1 select-none"
      />

      {/* Right: Account Capsule + Settings Gear + Divider + Native Window Controls */}
      <div className="flex h-full shrink-0 items-center">
        {!authenticated && (
          <div className="mr-1.5 flex items-center gap-1">
            <button
              type="button"
              onClick={cycleThemeMode}
              title={translate("主题：{p0}", { p0: (THEME_LABEL[themeMode]) })}
              aria-label={translate("切换主题，当前：{p0}", { p0: (THEME_LABEL[themeMode]) })}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.95]"
            >
              <ThemeIcon className="h-4 w-4" />
            </button>
            <div className="mx-1 h-4 w-px bg-ft-border" />
          </div>
        )}
        {authenticated && user && (
          <div className="mr-1.5 flex items-center gap-1">
            {/* Account capsule + popover */}
            <div ref={accountMenuRef} className="relative">
              <button
                type="button"
                onClick={() => setAccountOpen((v) => !v)}
                aria-haspopup="menu"
                aria-expanded={accountOpen}
                className={`flex h-8 max-w-[180px] items-center gap-2 rounded-lg px-1.5 text-ft-primary transition-colors duration-150 ${
                  accountOpen ? 'bg-ft-active' : 'hover:bg-ft-hover'
                }`}
              >
                {showAvatarImg ? (
                  <img
                    src={avatarUrl!}
                    alt={accountName}
                    onError={() => setAvatarFailed(true)}
                    className="h-6 w-6 shrink-0 rounded-full object-cover"
                  />
                ) : (
                  <div className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-ft-active text-[11px] font-semibold text-ft-primary">
                    {accountInitial}
                  </div>
                )}
                <span className="truncate text-ft-nav font-medium">{accountName}</span>
                <ChevronDown
                  className={`h-3 w-3 shrink-0 text-ft-secondary transition-transform duration-150 ${
                    accountOpen ? 'rotate-180' : ''
                  }`}
                />
              </button>

              {accountPresence.mounted && (
                <div
                  role="menu"
                  className={`absolute right-0 top-full z-50 mt-2 w-64 origin-top-right rounded-2xl border border-ft-border-strong bg-ft-popover p-2 shadow-ft-popover backdrop-blur-xl ${
                    accountPresence.exiting
                      ? 'ft-popover-exit pointer-events-none'
                      : 'ft-popover-enter'
                  }`}
                >
                  {/* Clean borderless profile header */}
                  <div className="flex items-center gap-3 px-2.5 py-2">
                    {showAvatarImg ? (
                      <img
                        src={avatarUrl!}
                        alt={accountName}
                        onError={() => setAvatarFailed(true)}
                        className="h-9 w-9 shrink-0 rounded-full object-cover"
                      />
                    ) : (
                      <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-ft-active text-ft-body font-semibold text-ft-primary">
                        {accountInitial}
                      </div>
                    )}
                    <div className="min-w-0 flex-1">
                      <div className="truncate text-ft-nav font-semibold text-ft-primary">
                        {accountName}
                      </div>
                      <div
                        className="mt-0.5 truncate text-ft-meta text-ft-muted"
                        title={baseUrl || undefined}
                      >
                        @{user.username} · {instanceHost}
                      </div>
                    </div>
                  </div>

                  <div className="my-1.5 border-t border-ft-border" />

                  {/* Actions */}
                  <div className="space-y-0.5">
                    <button
                      type="button"
                      role="menuitem"
                      disabled={globalRefreshing}
                      onClick={() => {
                        setAccountOpen(false);
                        void runGlobalRefresh();
                      }}
                      className="flex w-full items-center justify-between rounded-lg px-2.5 py-2 text-left text-ft-nav text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-60"
                    >
                      <span className="flex items-center gap-2">
                        <RefreshCw
                          className={`h-3.5 w-3.5 text-ft-secondary ${
                            globalRefreshing ? 'animate-spin' : ''
                          }`}
                        />
                        <span>{translate("全局刷新")}</span>
                      </span>
                      {globalRefreshing && (
                        <span className="text-ft-meta text-ft-muted">{translate("刷新中…")}</span>
                      )}
                    </button>

                    <button
                      type="button"
                      role="menuitem"
                      onClick={cycleThemeMode}
                      className="flex w-full items-center justify-between rounded-lg px-2.5 py-2 text-left text-ft-nav text-ft-primary transition-colors hover:bg-ft-hover"
                    >
                      <span className="flex items-center gap-2">
                        <ThemeIcon className="h-3.5 w-3.5 text-ft-secondary" />
                        <span>{translate("外观主题")}</span>
                      </span>
                      <span className="text-ft-meta text-ft-muted">{THEME_LABEL[themeMode]}</span>
                    </button>

                    {user.role === 'admin' && baseUrl && (
                      <a
                        href={`${baseUrl.replace(/\/+$/, '')}/settings`}
                        target="_blank"
                        rel="noopener noreferrer"
                        onClick={() => setAccountOpen(false)}
                        role="menuitem"
                        className="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-ft-nav text-ft-primary transition-colors hover:bg-ft-hover"
                      >
                        <ExternalLink className="h-3.5 w-3.5 text-ft-secondary" />
                        <span>{translate("打开管理后台")}</span>
                      </a>
                    )}
                  </div>

                  <div className="my-1.5 border-t border-ft-border" />

                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setAccountOpen(false);
                      setLogoutConfirmOpen(true);
                    }}
                    className="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-ft-nav text-ft-danger transition-colors hover:bg-ft-danger-bg"
                  >
                    <LogOut className="h-3.5 w-3.5" />
                    <span>{translate("退出登录")}</span>
                  </button>
                </div>
              )}
            </div>

            {/* Mini Player Mode */}
            <button
              type="button"
              onClick={() => void miniWindowToggle({ visible: true, hideMain: true })}
              title={translate("迷你模式")}
              aria-label={translate("迷你模式")}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.95]"
            >
              <PictureInPicture2 className="h-4 w-4" />
            </button>

            {/* Settings Gear */}
            <button
              type="button"
              onClick={() => setPrimaryTab('settings')}
              title={translate("设置")}
              aria-label={translate("设置")}
              aria-current={isSettingsActive ? 'page' : undefined}
              className={`flex h-8 w-8 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.95] ${
                isSettingsActive
                  ? 'bg-ft-active text-ft-primary'
                  : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
              }`}
            >
              <Settings className="h-4 w-4" />
            </button>

            <div className="mx-1 h-4 w-px bg-ft-border" />
          </div>
        )}

        {/* Native Windows Controls */}
        <div className="flex items-center gap-0.5 pr-2">
          <button
            type="button"
            onClick={() => void windowMinimize()}
            aria-label={translate("最小化")}
            className="flex h-8 w-11 items-center justify-center rounded-lg text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary"
          >
            <Minus className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            onClick={() => void handleToggleMaximize()}
            aria-label={maximized ? translate("还原窗口") : translate("最大化")}
            className="flex h-8 w-11 items-center justify-center rounded-lg text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary"
          >
            {maximized ? <Minimize2 className="h-3 w-3" /> : <Square className="h-3 w-3" />}
          </button>
          <button
            type="button"
            onClick={() => void windowClose()}
            aria-label={translate("关闭窗口")}
            className="flex h-8 w-11 items-center justify-center rounded-lg text-ft-secondary transition-colors duration-150 hover:bg-ft-danger hover:text-ft-danger-fg"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
      </div>

      <ConfirmDialog
        open={logoutConfirmOpen}
        onClose={() => setLogoutConfirmOpen(false)}
        onConfirm={() => void handleLogoutAndReturnToLogin()}
        title={translate("退出登录？")}
        description={translate("将停止当前播放并清除本机内存中的账号数据，重新登录后可恢复云端收藏与歌单。")}
        confirmLabel={translate("退出登录")}
        danger
      />
    </header>
  );
}
