import { useAuthStore } from '../stores/authStore';
import { useEntityCacheStore } from '../stores/entityCacheStore';
import { useLibraryStore } from '../stores/libraryStore';
import { useNavStore } from '../stores/navStore';
import { usePlayerStore } from '../stores/playerStore';
import { usePlaylistStore } from '../stores/playlistStore';
import { showToast } from '../stores/toastStore';
import { saveBrowsingSnapshot, SNAPSHOT_VERSION } from './browsingSnapshot';
import { apiGetSession } from './ipc';

const GLOBAL_REFRESH_TIMEOUT_MS = 30_000;

let activeGlobalRefresh: Promise<boolean> | null = null;

export function persistCurrentBrowsingSnapshot(): void {
  const auth = useAuthStore.getState();
  if (!auth.authenticated || auth.mustChangePassword || !auth.baseUrl || !auth.user?.accountId) {
    return;
  }
  const lib = useLibraryStore.getState();
  const pl = usePlaylistStore.getState();
  saveBrowsingSnapshot(auth.baseUrl, auth.user.accountId, {
    version: SNAPSHOT_VERSION,
    updatedAtMs: Date.now(),
    sources: lib.sources,
    history: lib.history,
    randomTracks: lib.randomTracks,
    tracks: lib.tracks,
    playlists: pl.playlists,
    pinnedItems: pl.pinnedItems,
    favoritePlaylistId: pl.favoritePlaylistId,
    favoriteIds: Array.from(pl.favoriteIds),
  });
}

/**
 * Full account-scoped refresh (mirrors Android AccountDrawer refresh).
 * Deduplicates concurrent calls, verifies session, clears entity detail caches,
 * reloads account + home data in parallel, triggers active view reload, and persists snapshot.
 */
export async function runGlobalRefresh(): Promise<boolean> {
  if (activeGlobalRefresh) return activeGlobalRefresh;

  const task = (async () => {
    const nav = useNavStore.getState();
    nav.setGlobalRefreshing(true);

    let timeoutId: number | null = null;
    try {
      const work = (async () => {
        const auth = useAuthStore.getState();
        if (!auth.authenticated || auth.mustChangePassword) return false;

        // 1. Verify session first; bail cleanly if expired.
        try {
          const session = await apiGetSession();
          if (!session.authenticated) {
            await auth.handleSessionExpired();
            return false;
          }
          if (session.user) {
            useAuthStore.setState({
              baseUrl: session.baseUrl || auth.baseUrl,
              user: session.user,
              mustChangePassword: session.mustChangePassword,
              sessionVerified: true,
            });
          }
        } catch {
          // Network/transient failure during session check: still report partial failure below
          // without forcing logout.
        }

        // 2. Clear cached entity details so all detail views reload fresh data.
        useEntityCacheStore.getState().clearAll();

        // 3. Reload core account & home stores in parallel.
        const lib = useLibraryStore.getState();
        const pl = usePlaylistStore.getState();
        const player = usePlayerStore.getState();
        const results = await Promise.allSettled([
          lib.fetchSources(),
          pl.loadAll(),
          lib.fetchTracks(true),
          lib.fetchRandomTracks(false),
          lib.fetchHistory(),
          player.hydrateSessionPlayback(),
        ]);

        // 4. Ask non-home/non-library routes (discover, history, search, detail views)
        // to reload in-place without double-fetching home/library data we just reloaded.
        const routeKind = useNavStore.getState().route.kind;
        if (routeKind !== 'home' && routeKind !== 'library') {
          useNavStore.getState().triggerRefresh();
        }

        // 5. Persist updated local snapshot.
        persistCurrentBrowsingSnapshot();

        const hasRejected = results.some((r) => r.status === 'rejected');
        const nextLib = useLibraryStore.getState();
        const nextPl = usePlaylistStore.getState();
        const hasStoreError = Boolean(
          nextLib.sourcesError ||
            nextLib.error ||
            nextLib.randomError ||
            nextLib.historyError ||
            nextPl.playlistsError ||
            nextPl.favoritesError ||
            nextPl.pinsError
        );

        if (hasRejected || hasStoreError) {
          showToast('info', '部分数据刷新失败，请稍后重试');
          return false;
        }
        showToast('success', '已全局刷新', { durationMs: 1800 });
        return true;
      })();

      const timeout = new Promise<boolean>((resolve) => {
        timeoutId = window.setTimeout(() => {
          showToast('info', '刷新超时，部分数据可能未更新');
          resolve(false);
        }, GLOBAL_REFRESH_TIMEOUT_MS);
      });

      return await Promise.race([work, timeout]);
    } finally {
      if (timeoutId !== null) window.clearTimeout(timeoutId);
      useNavStore.getState().setGlobalRefreshing(false);
      activeGlobalRefresh = null;
    }
  })();

  activeGlobalRefresh = task;
  return task;
}
