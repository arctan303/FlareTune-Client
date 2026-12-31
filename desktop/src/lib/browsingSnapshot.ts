import type {
  HistoryResponse,
  LibraryPinItem,
  PlaylistSummary,
  SourceInfo,
  UnifiedTrack,
} from '../types/ipc';

export const SNAPSHOT_VERSION = 1;
const SNAPSHOT_KEY_PREFIX = 'flaretune.desktop.snapshot.v1.';
const MAX_SNAPSHOT_BYTES = 512 * 1024; // 512 KB UTF-8 budget
const MAX_SOURCES = 16;
const MAX_HISTORY_ITEMS = 27;
const MAX_RANDOM_TRACKS = 24;
const MAX_HOME_TRACKS = 24;
const MAX_PLAYLISTS = 100;
const MAX_PINNED_ITEMS = 100;
const MAX_FAVORITE_IDS = 2000;

export interface BrowsingSnapshot {
  version: number;
  updatedAtMs: number;
  sources: SourceInfo[];
  history: HistoryResponse | null;
  randomTracks: UnifiedTrack[];
  tracks: UnifiedTrack[];
  playlists: PlaylistSummary[];
  pinnedItems: LibraryPinItem[];
  favoritePlaylistId: string | null;
  favoriteIds: string[];
}

function normalizeOrigin(baseUrl: string): string {
  return baseUrl.trim().replace(/\/+$/, '').toLowerCase();
}

export function getBrowsingSnapshotKey(baseUrl: string, accountId: string): string | null {
  const origin = normalizeOrigin(baseUrl);
  const acc = accountId.trim();
  if (!origin || !acc) return null;
  return `${SNAPSHOT_KEY_PREFIX}${origin}|${acc}`;
}

function utf8ByteLength(text: string): number {
  if (typeof TextEncoder !== 'undefined') {
    return new TextEncoder().encode(text).length;
  }
  return text.length * 2;
}

function stripTrackTransientFields(track: UnifiedTrack): UnifiedTrack {
  // Never persist playable stream URLs or transient signed URLs in the display-only snapshot.
  const copy = { ...track } as UnifiedTrack & { audioUrl?: string; streamUrl?: string };
  if ('audioUrl' in copy) delete copy.audioUrl;
  if ('streamUrl' in copy) delete copy.streamUrl;
  return copy;
}

function boundSnapshot(input: BrowsingSnapshot): BrowsingSnapshot {
  const history: HistoryResponse | null = input.history
    ? {
        ...input.history,
        tracks: (input.history.tracks ?? [])
          .slice(0, MAX_HISTORY_ITEMS)
          .map((t) => stripTrackTransientFields(t) as typeof t),
        artists: (input.history.artists ?? []).slice(0, MAX_HISTORY_ITEMS),
        collections: (input.history.collections ?? []).slice(0, MAX_HISTORY_ITEMS),
      }
    : null;

  return {
    version: SNAPSHOT_VERSION,
    updatedAtMs: Number.isFinite(input.updatedAtMs) ? input.updatedAtMs : Date.now(),
    sources: (input.sources ?? []).slice(0, MAX_SOURCES),
    history,
    randomTracks: (input.randomTracks ?? []).slice(0, MAX_RANDOM_TRACKS).map(stripTrackTransientFields),
    tracks: (input.tracks ?? []).slice(0, MAX_HOME_TRACKS).map(stripTrackTransientFields),
    playlists: (input.playlists ?? []).slice(0, MAX_PLAYLISTS),
    pinnedItems: (input.pinnedItems ?? []).slice(0, MAX_PINNED_ITEMS),
    favoritePlaylistId: input.favoritePlaylistId ?? null,
    favoriteIds: (input.favoriteIds ?? []).slice(0, MAX_FAVORITE_IDS),
  };
}

export function isSnapshotEmpty(snapshot: BrowsingSnapshot): boolean {
  return (
    snapshot.sources.length === 0 &&
    !snapshot.history &&
    snapshot.randomTracks.length === 0 &&
    snapshot.tracks.length === 0 &&
    snapshot.playlists.length === 0 &&
    snapshot.pinnedItems.length === 0 &&
    snapshot.favoriteIds.length === 0
  );
}

export function loadBrowsingSnapshot(baseUrl: string, accountId: string): BrowsingSnapshot | null {
  if (typeof window === 'undefined') return null;
  const key = getBrowsingSnapshotKey(baseUrl, accountId);
  if (!key) return null;
  try {
    const raw = window.localStorage.getItem(key);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<BrowsingSnapshot>;
    if (!parsed || parsed.version !== SNAPSHOT_VERSION) {
      window.localStorage.removeItem(key);
      return null;
    }
    const candidate = boundSnapshot({
      version: SNAPSHOT_VERSION,
      updatedAtMs: typeof parsed.updatedAtMs === 'number' ? parsed.updatedAtMs : 0,
      sources: Array.isArray(parsed.sources) ? parsed.sources : [],
      history: parsed.history && typeof parsed.history === 'object' ? parsed.history : null,
      randomTracks: Array.isArray(parsed.randomTracks) ? parsed.randomTracks : [],
      tracks: Array.isArray(parsed.tracks) ? parsed.tracks : [],
      playlists: Array.isArray(parsed.playlists) ? parsed.playlists : [],
      pinnedItems: Array.isArray(parsed.pinnedItems) ? parsed.pinnedItems : [],
      favoritePlaylistId:
        typeof parsed.favoritePlaylistId === 'string' ? parsed.favoritePlaylistId : null,
      favoriteIds: Array.isArray(parsed.favoriteIds)
        ? parsed.favoriteIds.filter((id): id is string => typeof id === 'string')
        : [],
    });
    return isSnapshotEmpty(candidate) ? null : candidate;
  } catch {
    try {
      window.localStorage.removeItem(key);
    } catch {
      // ignore storage errors
    }
    return null;
  }
}

export function saveBrowsingSnapshot(
  baseUrl: string,
  accountId: string,
  snapshot: BrowsingSnapshot
): boolean {
  if (typeof window === 'undefined') return false;
  const key = getBrowsingSnapshotKey(baseUrl, accountId);
  if (!key) return false;
  let candidate = boundSnapshot(snapshot);
  if (isSnapshotEmpty(candidate)) return false;

  try {
    for (let attempt = 0; attempt < 4; attempt += 1) {
      const encoded = JSON.stringify(candidate);
      if (utf8ByteLength(encoded) <= MAX_SNAPSHOT_BYTES) {
        window.localStorage.setItem(key, encoded);
        return true;
      }
      if (attempt === 0) {
        candidate = {
          ...candidate,
          tracks: candidate.tracks.slice(0, 12),
          randomTracks: candidate.randomTracks.slice(0, 12),
          playlists: candidate.playlists.slice(0, 40),
        };
      } else if (attempt === 1) {
        candidate = {
          ...candidate,
          tracks: candidate.tracks.slice(0, 6),
          randomTracks: candidate.randomTracks.slice(0, 6),
          history: candidate.history
            ? {
                ...candidate.history,
                tracks: (candidate.history.tracks ?? []).slice(0, 12),
                artists: (candidate.history.artists ?? []).slice(0, 12),
                collections: (candidate.history.collections ?? []).slice(0, 12),
              }
            : null,
        };
      } else if (attempt === 2) {
        candidate = {
          ...candidate,
          favoriteIds: candidate.favoriteIds.slice(0, 500),
          playlists: candidate.playlists.slice(0, 20),
          pinnedItems: candidate.pinnedItems.slice(0, 30),
        };
      } else {
        return false;
      }
    }
    return false;
  } catch {
    return false;
  }
}

export function clearBrowsingSnapshot(baseUrl: string, accountId: string): void {
  if (typeof window === 'undefined') return;
  const key = getBrowsingSnapshotKey(baseUrl, accountId);
  if (!key) return;
  try {
    window.localStorage.removeItem(key);
  } catch {
    // ignore storage errors
  }
}
