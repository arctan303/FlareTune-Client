import { getLocale, languageTag, t as translate } from '../i18n';
import { localizeError, type LocalizedError } from '../i18n/errorMessages';
import { invoke } from '@tauri-apps/api/core';
import { emitTo, listen, type UnlistenFn } from '@tauri-apps/api/event';
import { getCurrentWindow } from '@tauri-apps/api/window';
import type {
  AccountLibraryResponse,
  AdmitTrackResponse,
  AlbumDetailResponse,
  AlbumListResponse,
  ArtistDetailResponse,
  ArtistGroupCandidatesResponse,
  ArtistGroupListResponse,
  ArtistGroupMutationResponse,
  ArtistListResponse,
  ArtistPhotoAutomaticResult,
  ArtistPhotoCandidate,
  ArtistPhotoWorkspace,
  AudioCacheStats,
  AudioFftEvent,
  AudioQuality,
  AudioStateEvent,
  CatalogArtistCredit,
  CatalogArtistDetail,
  CatalogEntityCandidate,
  CatalogTrackDetail,
  FavoriteToggleResponse,
  HistoryClearKind,
  HistoryResponse,
  IpcError,
  ListeningPreferences,
  ListeningPreferencesResponse,
  LyricsCandidatesResponse,
  LyricsPreviewResponse,
  PlayStatsResponse,
  LyricsHitRect,
  LyricsResponse,
  LyricsSyncEvent,
  LyricsUnlockHoverEvent,
  LyricsWindowState,
  LyricsWorkspaceResponse,
  MiniWindowState,
  NativePrefs,
  PersistedPlaybackStore,
  PlaybackCheckpoint,
  PlaybackCheckpointResponse,
  PlayEventInput,
  PlaylistDeleteResponse,
  PlaylistDetailResponse,
  PlaylistListResponse,
  PlaylistMutationResponse,
  RecordListenResponse,
  SearchResponse,
  SessionState,
  SongClickAction,
  SourcesResponse,
  StorageInfo,
  TrackListResponse,
  UnifiedArtist,
  UnifiedTrack,
} from '../types/ipc';

export type MediaKeyAction = 'play_pause' | 'play' | 'pause' | 'next' | 'prev' | 'stop';

export interface MediaKeyEvent {
  action: MediaKeyAction;
}

export type MicaMode = 'mica' | 'mica_alt' | 'acrylic' | 'none';

export interface MicaResult {
  applied: boolean;
  fallback: string;
}

export function isTauriRuntime(): boolean {
  if (typeof window === 'undefined') return false;
  const w = window as unknown as Record<string, unknown>;
  return Boolean(w.__TAURI_INTERNALS__ || w.__TAURI__);
}

export function normalizeIpcError(err: unknown): LocalizedError {
  if (err && typeof err === 'object') {
    const obj = err as Record<string, unknown>;
    if (typeof obj.code === 'string' && typeof obj.message === 'string') {
      return localizeError({
        code: obj.code,
        message: obj.message,
        status: typeof obj.status === 'number' ? obj.status : undefined,
      });
    }
    if (typeof obj.message === 'string') {
      return localizeError({ code: 'UNKNOWN_ERROR', message: obj.message });
    }
  }
  if (typeof err === 'string') {
    try {
      const parsed = JSON.parse(err) as Partial<IpcError>;
      if (parsed.code && parsed.message) {
        return localizeError({
          code: parsed.code,
          message: parsed.message,
          status: parsed.status,
        });
      }
    } catch {
      // plain string error
    }
    return localizeError({ code: 'IPC_ERROR', message: err });
  }
  return localizeError({ code: 'UNKNOWN_ERROR' });
}

// Auth / probe / session commands handle 401 themselves (wrong password, wrong current password,
// failed login, login-page instance probe, or session bootstrap already handled by callers).
const UNAUTHENTICATED_401_COMMANDS = new Set([
  'api_login',
  'api_logout',
  'api_change_password',
  'api_google_exchange',
  'api_check_instance',
  'api_get_session',
  'api_get_cached_session',
]);

let sessionUnauthorizedHandler: (() => void) | null = null;

/** Registered by authStore so real mid-session HTTP 401 responses return the app to the login page. */
export function setSessionUnauthorizedHandler(handler: (() => void) | null): void {
  sessionUnauthorizedHandler = handler;
}

export function isSessionUnauthorizedError(cmd: string, err: unknown): boolean {
  if (UNAUTHENTICATED_401_COMMANDS.has(cmd)) return false;
  return normalizeIpcError(err).status === 401;
}

async function safeInvoke<T>(cmd: string, args?: Record<string, unknown>): Promise<T> {
  if (!isTauriRuntime()) {
    // Browser preview (`npm run dev`): commands without an explicit preview stub
    // fail with a readable, localized error instead of a raw Tauri/TypeError crash.
    throw {
      code: 'PREVIEW_MODE',
      message: translate('当前处于纯浏览器预览模式，该操作仅在 Tauri 桌面端可用。'),
    } satisfies IpcError;
  }
  try {
    return await invoke<T>(cmd, args);
  } catch (err) {
    if (isSessionUnauthorizedError(cmd, err)) sessionUnauthorizedHandler?.();
    throw normalizeIpcError(err);
  }
}

// --- Browser preview fallback channel for cross-tab desktop lyrics preview ---
const LYRICS_CHANNEL_NAME = 'flaretune-lyrics-sync';

// --- Auth & Core API Commands ---

export async function apiLogin(params: {
  baseUrl: string;
  username: string;
  password: string;
}): Promise<SessionState> {
  if (!isTauriRuntime()) {
    throw localizeError({ code: 'PREVIEW_MODE_INSTANCE' });
  }
  return safeInvoke<SessionState>('api_login', params);
}

export async function apiLogout(): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('api_logout', {});
}

export interface InstanceStatus {
  state: string;
  serverVersion?: string | null;
  clientApiVersion?: number | null;
}

export async function apiCheckInstance(baseUrl: string): Promise<InstanceStatus> {
  if (!isTauriRuntime()) {
    return { state: 'ready', serverVersion: null, clientApiVersion: null };
  }
  return safeInvoke<InstanceStatus>('api_check_instance', { baseUrl });
}

export async function apiChangePassword(params: {
  currentPassword: string;
  newPassword: string;
}): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('api_change_password', params);
}

export interface GoogleLoginStatus {
  enabled: boolean;
  nativeEnabled: boolean;
  desktopLoopback: boolean;
}

export async function apiGoogleStatus(baseUrl: string): Promise<GoogleLoginStatus> {
  if (!isTauriRuntime()) {
    return { enabled: false, nativeEnabled: false, desktopLoopback: false };
  }
  return safeInvoke<GoogleLoginStatus>('api_google_status', { baseUrl });
}

export async function startGoogleLoopbackListener(): Promise<number> {
  if (!isTauriRuntime()) {
    throw localizeError({ code: 'PREVIEW_MODE_GOOGLE' });
  }
  return safeInvoke<number>('start_google_loopback_listener', {
    language: languageTag(getLocale()),
  });
}

export async function cancelGoogleLoopbackListener(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    await invoke<void>('cancel_google_loopback_listener', {});
  } catch {
    // ignore
  }
}

export async function apiGoogleExchange(params: {
  baseUrl: string;
  code: string;
  codeVerifier: string;
}): Promise<SessionState> {
  if (!isTauriRuntime()) {
    throw localizeError({ code: 'PREVIEW_MODE_INSTANCE' });
  }
  return safeInvoke<SessionState>('api_google_exchange', params);
}

export async function openExternalUrl(url: string): Promise<void> {
  if (!isTauriRuntime()) {
    window.open(url, '_blank', 'noopener,noreferrer');
    return;
  }
  return safeInvoke<void>('open_external_url', { url });
}

export async function takeGoogleCallback(): Promise<string | null> {
  if (!isTauriRuntime()) return null;
  try {
    const url = await invoke<string | null>('take_google_callback');
    return typeof url === 'string' && url ? url : null;
  } catch {
    return null;
  }
}

export async function listenGoogleCallback(handler: () => void): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen('native://google-callback', () => {
    handler();
  });
}

export async function takeFailedShortcuts(): Promise<string[]> {
  if (!isTauriRuntime()) return [];
  try {
    const failed = await invoke<string[]>('take_failed_shortcuts');
    return Array.isArray(failed) ? failed : [];
  } catch {
    return [];
  }
}

export async function apiGetCachedSession(): Promise<SessionState> {
  if (!isTauriRuntime()) {
    return {
      baseUrl: '',
      authenticated: false,
      mustChangePassword: false,
      user: null,
    };
  }
  return safeInvoke<SessionState>('api_get_cached_session', {});
}

export async function apiGetSession(params?: { baseUrl?: string }): Promise<SessionState> {
  if (!isTauriRuntime()) {
    return {
      baseUrl: params?.baseUrl ?? '',
      authenticated: false,
      mustChangePassword: false,
      user: null,
    };
  }
  return safeInvoke<SessionState>('api_get_session', params ?? {});
}

export async function apiFetchTracks(params?: {
  limit?: number;
  cursor?: string | null;
  language?: string | null;
  source?: string | null;
  sort?: 'desc' | 'asc' | 'recently_added';
}): Promise<TrackListResponse> {
  if (!isTauriRuntime()) {
    return { tracks: [], nextCursor: null };
  }
  return safeInvoke<TrackListResponse>('api_fetch_tracks', params ?? {});
}

export async function apiSearch(params: {
  q: string;
  type?: 'all' | 'tracks' | 'artists' | 'albums';
  source?: string | null;
  language?: string | null;
  limit?: number;
  cursor?: string | null;
}): Promise<SearchResponse> {
  if (!isTauriRuntime()) {
    return { tracks: [], artists: [], albums: [], nextCursor: null, sourceWarnings: [] };
  }
  return safeInvoke<SearchResponse>('api_search', params);
}

export async function apiFetchLyrics(params: { trackId: string }): Promise<LyricsResponse> {
  if (!isTauriRuntime()) {
    return {
      version: 2,
      status: 'not_found',
      source: null,
      format: null,
      syncMode: 'none',
      lines: [],
      translation: { supported: false, state: 'unavailable' },
    };
  }
  return safeInvoke<LyricsResponse>('api_fetch_lyrics', params);
}

// --- Phase 1: Sources, Random Tracks & Library Pins ---

export async function apiListSources(): Promise<SourcesResponse> {
  if (!isTauriRuntime()) {
    return {
      sources: [
        { id: 'local', displayName: translate('曲库'), isExternal: false, status: 'ready', connected: true },
      ],
    };
  }
  return safeInvoke<SourcesResponse>('api_list_sources', {});
}

export async function apiRandomTracks(params?: {
  limit?: number;
  exclude?: string;
}): Promise<TrackListResponse> {
  if (!isTauriRuntime()) {
    return { tracks: [], nextCursor: null };
  }
  return safeInvoke<TrackListResponse>('api_random_tracks', params ?? {});
}

export async function apiGetLibrary(): Promise<AccountLibraryResponse> {
  if (!isTauriRuntime()) {
    return { revision: 0, updatedAt: null, items: [] };
  }
  return safeInvoke<AccountLibraryResponse>('api_get_library', {});
}

export async function apiToggleLibraryPin(params: {
  action: 'add' | 'remove';
  item: { kind: 'artist' | 'album'; id: string; source?: string | null };
}): Promise<AccountLibraryResponse> {
  if (!isTauriRuntime()) {
    return { revision: 0, updatedAt: null, items: [] };
  }
  return safeInvoke<AccountLibraryResponse>('api_toggle_library_pin', params);
}

// --- Phase 1: Favorites & Playlists ---

export async function apiListFavorites(): Promise<PlaylistDetailResponse> {
  if (!isTauriRuntime()) {
    return {
      playlist: {
        id: 'fav',
        kind: 'favorite',
        name: translate('我的收藏'),
        revision: 0,
        songCount: 0,
        tracks: [],
      },
    };
  }
  return safeInvoke<PlaylistDetailResponse>('api_list_favorites', {});
}

export async function apiToggleFavorite(params: {
  trackId: string;
  favorite?: boolean;
}): Promise<FavoriteToggleResponse> {
  if (!isTauriRuntime()) {
    return {
      favorite: Boolean(params.favorite),
      playlist: {
        id: 'fav',
        kind: 'favorite',
        name: translate('我的收藏'),
        revision: 0,
        songCount: 0,
        tracks: [],
      },
    };
  }
  return safeInvoke<FavoriteToggleResponse>('api_toggle_favorite', params);
}

export async function apiListPlaylists(): Promise<PlaylistListResponse> {
  if (!isTauriRuntime()) {
    return { playlists: [] };
  }
  return safeInvoke<PlaylistListResponse>('api_list_playlists', {});
}

export async function apiGetPlaylist(params: { id: string }): Promise<PlaylistDetailResponse> {
  if (!isTauriRuntime()) {
    return {
      playlist: {
        id: params.id,
        kind: 'normal',
        name: translate('歌单'),
        revision: 0,
        songCount: 0,
        tracks: [],
      },
    };
  }
  return safeInvoke<PlaylistDetailResponse>('api_get_playlist', params);
}

export async function apiCreatePlaylist(params: {
  name: string;
  description?: string | null;
  trackIds?: string[];
  idempotencyKey?: string;
}): Promise<PlaylistMutationResponse> {
  return safeInvoke<PlaylistMutationResponse>('api_create_playlist', params);
}

export async function apiUpdatePlaylist(params: {
  id: string;
  expectedRevision: number;
  name?: string;
  description?: string | null;
}): Promise<PlaylistMutationResponse> {
  return safeInvoke<PlaylistMutationResponse>('api_update_playlist', params);
}

export async function apiDeletePlaylist(params: {
  id: string;
  expectedRevision: number;
}): Promise<PlaylistDeleteResponse> {
  return safeInvoke<PlaylistDeleteResponse>('api_delete_playlist', params);
}

export async function apiAddPlaylistTracks(params: {
  id: string;
  expectedRevision: number;
  trackIds: string[];
}): Promise<PlaylistMutationResponse> {
  return safeInvoke<PlaylistMutationResponse>('api_add_playlist_tracks', params);
}

export async function apiRemovePlaylistTracks(params: {
  id: string;
  expectedRevision: number;
  trackIds: string[];
}): Promise<PlaylistMutationResponse> {
  return safeInvoke<PlaylistMutationResponse>('api_remove_playlist_tracks', params);
}

// --- Phase 1: Artists, Albums & Artist Groups ---

export async function apiListArtists(params?: {
  limit?: number;
  cursor?: string | null;
  language?: string | null;
  source?: string | null;
}): Promise<ArtistListResponse> {
  if (!isTauriRuntime()) {
    return { artists: [], nextCursor: null };
  }
  return safeInvoke<ArtistListResponse>('api_list_artists', params ?? {});
}

export async function apiGetArtist(params: {
  id: string;
  limit?: number;
  cursor?: string | null;
  source?: string | null;
  visit?: boolean;
}): Promise<ArtistDetailResponse> {
  return safeInvoke<ArtistDetailResponse>('api_get_artist', params);
}

export async function apiResolveArtist(name: string): Promise<UnifiedArtist | null> {
  if (!isTauriRuntime()) {
    return null;
  }
  return safeInvoke<UnifiedArtist | null>('api_resolve_artist', { name });
}

export async function apiListAlbums(params?: {
  limit?: number;
  cursor?: string | null;
  language?: string | null;
  source?: string | null;
  artist?: string | null;
}): Promise<AlbumListResponse> {
  if (!isTauriRuntime()) {
    return { albums: [], nextCursor: null };
  }
  return safeInvoke<AlbumListResponse>('api_list_albums', params ?? {});
}

export async function apiGetAlbum(params: {
  id: string;
  limit?: number;
  cursor?: string | null;
}): Promise<AlbumDetailResponse> {
  return safeInvoke<AlbumDetailResponse>('api_get_album', params);
}

export async function apiListArtistGroups(): Promise<ArtistGroupListResponse> {
  if (!isTauriRuntime()) {
    return { revision: 0, groups: [] };
  }
  return safeInvoke<ArtistGroupListResponse>('api_list_artist_groups', {});
}

export async function apiSearchArtistGroupCandidates(params?: {
  q?: string;
  online?: boolean;
}): Promise<ArtistGroupCandidatesResponse> {
  if (!isTauriRuntime()) {
    return { candidates: [] };
  }
  return safeInvoke<ArtistGroupCandidatesResponse>(
    'api_search_artist_group_candidates',
    params ?? {}
  );
}

export async function apiCreateArtistGroup(params: {
  expectedRevision: number;
  memberIds: string[];
  name?: string;
  aliases?: string[];
}): Promise<ArtistGroupMutationResponse> {
  return safeInvoke<ArtistGroupMutationResponse>('api_create_artist_group', params);
}

export async function apiUpdateArtistGroup(params: {
  id: string;
  expectedRevision: number;
  name?: string;
  aliases?: string[];
}): Promise<ArtistGroupMutationResponse> {
  return safeInvoke<ArtistGroupMutationResponse>('api_update_artist_group', params);
}

export async function apiAddArtistGroupMember(params: {
  id: string;
  expectedRevision: number;
  artistId: string;
}): Promise<ArtistGroupMutationResponse> {
  return safeInvoke<ArtistGroupMutationResponse>('api_add_artist_group_member', params);
}

export async function apiRemoveArtistGroupMember(params: {
  id: string;
  expectedRevision: number;
  artistId: string;
}): Promise<ArtistGroupMutationResponse> {
  return safeInvoke<ArtistGroupMutationResponse>('api_remove_artist_group_member', params);
}

export async function apiDissolveArtistGroup(params: {
  id: string;
  expectedRevision: number;
}): Promise<ArtistGroupMutationResponse> {
  return safeInvoke<ArtistGroupMutationResponse>('api_dissolve_artist_group', params);
}

// --- Phase 1: Admit, Listen Events, History, Checkpoint & Preferences ---

export async function apiAdmitTrack(params: { trackId: string }): Promise<AdmitTrackResponse> {
  if (!isTauriRuntime()) {
    return { trackIds: [params.trackId], admitted: [], alreadyAdmitted: [params.trackId] };
  }
  return safeInvoke<AdmitTrackResponse>('api_admit_track', params);
}

export async function apiRecordListen(params: {
  events: PlayEventInput[];
}): Promise<RecordListenResponse> {
  if (!isTauriRuntime()) {
    return {
      recorded: 0,
      historyRevision: 0,
      acceptedEventIds: [],
      deferredEventIds: [],
      rejectedEventIds: [],
    };
  }
  return safeInvoke<RecordListenResponse>('api_record_listen', params);
}

export async function apiGetPlayStats(params?: { limit?: number }): Promise<PlayStatsResponse> {
  if (!isTauriRuntime()) {
    return { tracks: [], totalUniqueSongs: 0, totalPlays: 0 };
  }
  return safeInvoke<PlayStatsResponse>('api_get_play_stats', {
    limit: params?.limit ?? 50,
  });
}

export async function apiGetHistory(): Promise<HistoryResponse> {
  if (!isTauriRuntime()) {
    return { revision: 0, tracks: [], artists: [], collections: [] };
  }
  return safeInvoke<HistoryResponse>('api_get_history', {});
}

export async function apiClearHistory(params: {
  expectedRevision: number;
  kind: HistoryClearKind;
  ids?: string[];
}): Promise<HistoryResponse> {
  return safeInvoke<HistoryResponse>('api_clear_history', params);
}

export async function apiGetCheckpoint(params?: {
  summary?: boolean;
}): Promise<PlaybackCheckpointResponse> {
  if (!isTauriRuntime()) {
    return { checkpoint: null };
  }
  return safeInvoke<PlaybackCheckpointResponse>('api_get_checkpoint', params ?? {});
}

export async function apiSaveCheckpoint(
  params:
    | { clear: true }
    | {
        trackId: string;
        positionSec: number;
        queueTrackIds: string[];
        queueIndex: number;
        deviceId: string;
        deviceLabel: string;
      }
): Promise<{ checkpoint: PlaybackCheckpoint | null }> {
  if (!isTauriRuntime()) {
    if ('clear' in params && params.clear) {
      return { checkpoint: null };
    }
    const p = params as {
      trackId: string;
      positionSec: number;
      queueTrackIds: string[];
      queueIndex: number;
      deviceId: string;
      deviceLabel: string;
    };
    return {
      checkpoint: {
        ...p,
        revision: 1,
        updatedAt: Date.now(),
      },
    };
  }
  return safeInvoke<{ checkpoint: PlaybackCheckpoint | null }>('api_save_checkpoint', params);
}

export async function apiGetPreferences(): Promise<ListeningPreferencesResponse> {
  if (!isTauriRuntime()) {
    return { preferences: { songClickAction: 'insert', showLyricInterludes: true } };
  }
  return safeInvoke<ListeningPreferencesResponse>('api_get_preferences', {});
}

export async function apiSavePreferences(
  params: { songClickAction: SongClickAction } | { showLyricInterludes: boolean }
): Promise<Partial<ListeningPreferences>> {
  if (!isTauriRuntime()) {
    return params;
  }
  return safeInvoke<Partial<ListeningPreferences>>('api_save_preferences', params);
}

// --- Phase 1: Lyrics Workbench & Admin Track Edit ---

export async function apiGetLyricsWorkspace(params: {
  trackId: string;
}): Promise<LyricsWorkspaceResponse> {
  return safeInvoke<LyricsWorkspaceResponse>('api_get_lyrics_workspace', params);
}

export async function apiSearchLyrics(params: {
  trackId: string;
  title?: string;
  artist?: string;
  source?: string;
}): Promise<LyricsCandidatesResponse> {
  return safeInvoke<LyricsCandidatesResponse>('api_search_lyrics', params);
}

export async function apiPreviewLyrics(params: {
  trackId: string;
  candidates: Array<{ source: string; providerLyricId: string }>;
  searchTitle?: string;
  searchArtist?: string;
}): Promise<LyricsPreviewResponse> {
  return safeInvoke<LyricsPreviewResponse>('api_preview_lyrics', params);
}

export async function apiApplyLyrics(params: {
  trackId: string;
  expectedRevision: number;
  recordingVersion: string;
  etag: string | null;
  source: string;
  providerLyricId: string;
  searchTitle?: string;
  searchArtist?: string;
}): Promise<LyricsResponse> {
  return safeInvoke<LyricsResponse>('api_apply_lyrics', params);
}

export async function apiRescrapeLyrics(params: {
  trackId: string;
  expectedRevision: number;
  recordingVersion: string;
  etag: string | null;
}): Promise<LyricsResponse> {
  return safeInvoke<LyricsResponse>('api_rescrape_lyrics', params);
}

export async function apiSaveLyricsOffset(params: {
  trackId: string;
  deltaMs: number;
  etag: string | null;
}): Promise<LyricsResponse> {
  return safeInvoke<LyricsResponse>('api_save_lyrics_offset', params);
}

export async function apiUpdateTrack(params: {
  id: string;
  expectedUpdatedAt: string;
  title?: string;
  language?: string | null;
  updateLanguage?: boolean;
  artist?: string;
  artistIds?: string[];
  artistCredits?: CatalogArtistCredit[];
  album?: string;
  albumId?: string | null;
  updateAlbumId?: boolean;
  coverRef?: string | null;
  updateCoverRef?: boolean;
}): Promise<UnifiedTrack> {
  return safeInvoke<UnifiedTrack>('api_update_track', params);
}

// --- Catalog Edit Relations, Cover Upload, Single-Source Rename & Artist Photos ---

export async function apiGetCatalogTrack(trackId: string): Promise<CatalogTrackDetail> {
  return safeInvoke<CatalogTrackDetail>('api_get_catalog_track', { trackId });
}

export async function apiSearchLocalCatalogArtists(
  query?: string
): Promise<CatalogEntityCandidate[]> {
  const res = await safeInvoke<{ artists?: Array<Record<string, unknown>> }>(
    'api_search_local_catalog_artists',
    { query: query?.trim() || undefined }
  );
  return (res.artists ?? [])
    .filter((row) => (row.source ?? 'local') === 'local' && typeof row.id === 'string')
    .map((row) => ({
      id: String(row.id),
      name: String(row.displayName || row.name || row.originalName || row.id),
      source: 'local',
    }));
}

export async function apiSearchLocalCatalogAlbums(
  query?: string
): Promise<CatalogEntityCandidate[]> {
  const res = await safeInvoke<{ albums?: Array<Record<string, unknown>> }>(
    'api_search_local_catalog_albums',
    { query: query?.trim() || undefined }
  );
  return (res.albums ?? [])
    .filter((row) => (row.source ?? 'local') === 'local' && typeof row.id === 'string')
    .map((row) => ({
      id: String(row.id),
      name: String(row.displayName || row.title || row.originalName || row.id),
      subtitle: typeof row.artist === 'string' && row.artist.trim() ? row.artist.trim() : null,
      source: 'local',
    }));
}

export async function apiCreateLocalCatalogArtist(name: string): Promise<CatalogEntityCandidate> {
  const res = await safeInvoke<Record<string, unknown>>('api_create_local_catalog_artist', {
    name: name.trim(),
  });
  return {
    id: String(res.id),
    name: String(res.displayName || res.name || name.trim()),
    source: 'local',
  };
}

export async function apiCreateLocalCatalogAlbum(
  title: string,
  artistId?: string | null
): Promise<CatalogEntityCandidate> {
  const res = await safeInvoke<Record<string, unknown>>('api_create_local_catalog_album', {
    title: title.trim(),
    artistId: artistId?.trim() || undefined,
  });
  return {
    id: String(res.id),
    name: String(res.displayName || res.title || title.trim()),
    subtitle: typeof res.artist === 'string' && res.artist.trim() ? res.artist.trim() : null,
    source: 'local',
  };
}

export async function apiUploadCatalogCover(bytes: Uint8Array, mimeType: string): Promise<string> {
  const res = await safeInvoke<{ path?: string; url?: string }>('api_upload_catalog_cover', {
    bytes: Array.from(bytes),
    mimeType,
  });
  const raw = res.path || (res.url ? res.url.replace(/^\/media\/covers?\//, 'cover/') : '');
  if (!raw.startsWith('cover/')) {
    throw { code: 'INVALID_RESPONSE', message: translate('封面上传返回路径无效') } satisfies IpcError;
  }
  return raw;
}

export async function apiGetCatalogArtist(artistId: string): Promise<CatalogArtistDetail> {
  return safeInvoke<CatalogArtistDetail>('api_get_catalog_artist', { artistId });
}

export async function apiUpdateCatalogArtistName(params: {
  artistId: string;
  displayName: string;
  expectedUpdatedAt: string;
}): Promise<CatalogArtistDetail> {
  return safeInvoke<CatalogArtistDetail>('api_update_catalog_artist_name', params);
}

export async function apiGetArtistPhotoWorkspace(artistId: string): Promise<ArtistPhotoWorkspace> {
  return safeInvoke<ArtistPhotoWorkspace>('api_get_artist_photo_workspace', { artistId });
}

export async function apiSearchArtistPhotoCandidates(
  artistId: string,
  query?: string
): Promise<ArtistPhotoCandidate[]> {
  const res = await safeInvoke<{ candidates?: ArtistPhotoCandidate[] }>(
    'api_search_artist_photo_candidates',
    { artistId, query: query?.trim() || undefined }
  );
  return res.candidates ?? [];
}

export async function apiAutoArtistPhoto(
  artistId: string,
  expectedRevision: number
): Promise<ArtistPhotoAutomaticResult> {
  return safeInvoke<ArtistPhotoAutomaticResult>('api_auto_artist_photo', {
    artistId,
    expectedRevision,
  });
}

export async function apiSelectArtistPhoto(
  artistId: string,
  expectedRevision: number,
  candidate: ArtistPhotoCandidate
): Promise<ArtistPhotoWorkspace> {
  return safeInvoke<ArtistPhotoWorkspace>('api_select_artist_photo', {
    artistId,
    expectedRevision,
    candidate,
  });
}

export async function apiListLyricSources(trackId?: string): Promise<Record<string, string>> {
  try {
    const res = await safeInvoke<{ details?: Array<{ id?: string; name?: string }> }>(
      'api_list_lyric_sources',
      { trackId: trackId?.trim() || undefined }
    );
    const map: Record<string, string> = {};
    for (const row of res.details ?? []) {
      if (row.id && row.name && row.name.trim()) {
        map[row.id] = row.name.trim();
      }
    }
    return map;
  } catch {
    return {};
  }
}

export async function apiUploadArtistPhoto(
  artistId: string,
  expectedRevision: number,
  bytes: Uint8Array,
  mimeType: string
): Promise<ArtistPhotoWorkspace> {
  return safeInvoke<ArtistPhotoWorkspace>('api_upload_artist_photo', {
    artistId,
    expectedRevision,
    bytes: Array.from(bytes),
    mimeType,
  });
}

// --- Audio Engine Commands ---

export async function audioPlay(params: {
  track: UnifiedTrack;
  quality?: AudioQuality;
  startPositionSec?: number;
}): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_play', params);
}

export async function audioPause(): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_pause', {});
}

export async function audioResume(): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_resume', {});
}

export async function audioSeek(params: { positionSec: number }): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_seek', params);
}

export async function audioSetVolume(params: { volume: number }): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_set_volume', params);
}

export async function audioSetCrossfade(params: { durationMs: number }): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_set_crossfade', params);
}

export async function audioSetReplayGain(params: {
  enabled: boolean;
  preampDb?: number;
}): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_set_replay_gain', params);
}

export async function audioSetQuality(params: { quality: AudioQuality }): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_set_quality', params);
}

export async function audioSetFftEnabled(params: { enabled: boolean }): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('audio_set_fft_enabled', params);
}

export async function audioGetState(): Promise<AudioStateEvent | null> {
  if (!isTauriRuntime()) return null;
  try {
    return await safeInvoke<AudioStateEvent>('audio_get_state', {});
  } catch {
    return null;
  }
}

export async function audioGetCacheStats(): Promise<AudioCacheStats> {
  if (!isTauriRuntime()) {
    return { totalBytes: 0, entryCount: 0, limitBytes: 1024 * 1024 * 1024 };
  }
  return safeInvoke<AudioCacheStats>('audio_get_cache_stats', {});
}

export async function audioClearCache(): Promise<AudioCacheStats> {
  if (!isTauriRuntime()) {
    return { totalBytes: 0, entryCount: 0, limitBytes: 1024 * 1024 * 1024 };
  }
  return safeInvoke<AudioCacheStats>('audio_clear_cache', {});
}

export async function audioSetCacheLimit(params: { limitBytes: number }): Promise<AudioCacheStats> {
  if (!isTauriRuntime()) {
    return { totalBytes: 0, entryCount: 0, limitBytes: params.limitBytes };
  }
  return safeInvoke<AudioCacheStats>('audio_set_cache_limit', params);
}

export async function appGetStorageInfo(): Promise<StorageInfo> {
  if (!isTauriRuntime()) {
    return {
      isPortable: false,
      dataDir: '',
      audioCacheBytes: 0,
      audioCacheLimitBytes: 1024 * 1024 * 1024,
    };
  }
  return safeInvoke<StorageInfo>('app_get_storage_info', {});
}

// --- Native Window & Desktop Lyrics Commands ---

export async function lyricsWindowToggle(params?: {
  visible?: boolean;
}): Promise<LyricsWindowState> {
  if (!isTauriRuntime()) {
    return { visible: params?.visible ?? false, clickThrough: false };
  }
  return safeInvoke<LyricsWindowState>('lyrics_window_toggle', params ?? {});
}

export async function lyricsWindowSetClickThrough(params: {
  enabled: boolean;
}): Promise<LyricsWindowState> {
  if (!isTauriRuntime()) {
    return { visible: true, clickThrough: params.enabled };
  }
  return safeInvoke<LyricsWindowState>('lyrics_window_set_click_through', params);
}

export async function lyricsWindowGetState(): Promise<LyricsWindowState> {
  if (!isTauriRuntime()) {
    return { visible: false, clickThrough: false };
  }
  return safeInvoke<LyricsWindowState>('lyrics_window_get_state', {});
}

export async function lyricsWindowSetHitRects(rects: LyricsHitRect[]): Promise<void> {
  if (!isTauriRuntime()) return;
  return safeInvoke<void>('lyrics_window_set_hit_rects', { rects });
}

export async function windowGetNativePrefs(): Promise<NativePrefs> {
  if (!isTauriRuntime()) {
    return { closeToTray: true, autoHideFullscreen: true };
  }
  return safeInvoke<NativePrefs>('window_get_native_prefs', {});
}

export async function windowSetCloseToTray(params: { enabled: boolean }): Promise<NativePrefs> {
  if (!isTauriRuntime()) {
    return { closeToTray: params.enabled, autoHideFullscreen: true };
  }
  return safeInvoke<NativePrefs>('window_set_close_to_tray', params);
}

export async function lyricsSetAutoHideFullscreen(params: {
  enabled: boolean;
}): Promise<NativePrefs> {
  if (!isTauriRuntime()) {
    return { closeToTray: true, autoHideFullscreen: params.enabled };
  }
  return safeInvoke<NativePrefs>('lyrics_set_auto_hide_fullscreen', params);
}

export async function miniWindowToggle(params?: {
  visible?: boolean;
  hideMain?: boolean;
}): Promise<MiniWindowState> {
  if (!isTauriRuntime()) {
    return { visible: params?.visible ?? false, expanded: false };
  }
  return safeInvoke<MiniWindowState>('mini_window_toggle', params ?? {});
}

export async function miniWindowSetExpanded(params: {
  expanded: boolean;
}): Promise<MiniWindowState> {
  if (!isTauriRuntime()) {
    return { visible: true, expanded: params.expanded };
  }
  return safeInvoke<MiniWindowState>('mini_window_set_expanded', params);
}

export async function miniWindowGetState(): Promise<MiniWindowState> {
  if (!isTauriRuntime()) {
    return { visible: false, expanded: false };
  }
  return safeInvoke<MiniWindowState>('mini_window_get_state', {});
}

export async function lyricsEmitSync(payload: LyricsSyncEvent): Promise<void> {
  if (!isTauriRuntime()) {
    if (typeof BroadcastChannel !== 'undefined') {
      const ch = new BroadcastChannel(LYRICS_CHANNEL_NAME);
      ch.postMessage(payload);
      ch.close();
    }
    return;
  }
  try {
    await invoke<void>('lyrics_emit_sync', { payload });
  } catch {
    // Fallback to direct cross-window emitTo if command is unavailable
    try {
      await emitTo('lyrics', 'lyrics://sync', payload);
    } catch {
      // Ignore if lyrics window is closed
    }
  }
}

export async function miniEmitLyricsSync(payload: LyricsSyncEvent): Promise<void> {
  if (!isTauriRuntime()) {
    if (typeof BroadcastChannel !== 'undefined') {
      const ch = new BroadcastChannel(LYRICS_CHANNEL_NAME);
      ch.postMessage(payload);
      ch.close();
    }
    return;
  }
  try {
    await emitTo('mini', 'lyrics://sync', payload);
  } catch {
    // Ignore if mini window is closed
  }
}

export async function emitMediaKeyAction(action: MediaKeyAction): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    await emitTo('main', 'native://media-key', { action });
  } catch {
    // Ignore if main window is unavailable
  }
}

export async function windowApplyMica(params: {
  mode: MicaMode;
  dark?: boolean;
}): Promise<MicaResult> {
  if (!isTauriRuntime()) {
    return { applied: false, fallback: 'browser-preview' };
  }
  try {
    return await safeInvoke<MicaResult>('window_apply_mica', params);
  } catch {
    return { applied: false, fallback: 'css-translucent' };
  }
}

// --- Window Controls ---

export async function windowMinimize(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    await getCurrentWindow().minimize();
  } catch {
    // ignore
  }
}

export async function windowToggleMaximize(): Promise<boolean> {
  if (!isTauriRuntime()) return false;
  try {
    const win = getCurrentWindow();
    await win.toggleMaximize();
    return await win.isMaximized();
  } catch {
    return false;
  }
}

export async function windowIsMaximized(): Promise<boolean> {
  if (!isTauriRuntime()) return false;
  try {
    return await getCurrentWindow().isMaximized();
  } catch {
    return false;
  }
}

export async function windowClose(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    await getCurrentWindow().close();
  } catch {
    // ignore
  }
}

export async function windowStartDragging(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    await getCurrentWindow().startDragging();
  } catch {
    // ignore
  }
}

export type WindowResizeDirection =
  'East' | 'North' | 'NorthEast' | 'NorthWest' | 'South' | 'SouthEast' | 'SouthWest' | 'West';

export async function windowStartResizeDragging(direction: WindowResizeDirection): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    await getCurrentWindow().startResizeDragging(direction);
  } catch {
    // ignore
  }
}

// --- Tauri Event Listeners (with browser fallback) ---

export async function listenAudioState(
  handler: (event: AudioStateEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<AudioStateEvent>('audio://state', (ev) => handler(ev.payload));
}

export async function listenAudioFft(handler: (event: AudioFftEvent) => void): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<AudioFftEvent>('audio://fft', (ev) => handler(ev.payload));
}

export async function listenLyricsSync(
  handler: (event: LyricsSyncEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    if (typeof BroadcastChannel === 'undefined') return () => {};
    const ch = new BroadcastChannel(LYRICS_CHANNEL_NAME);
    ch.onmessage = (ev: MessageEvent<LyricsSyncEvent>) => {
      if (ev.data) handler(ev.data);
    };
    return () => ch.close();
  }
  return listen<LyricsSyncEvent>('lyrics://sync', (ev) => handler(ev.payload));
}

export async function requestLyricsSync(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    await emitTo('main', 'lyrics://request-sync', {});
  } catch {
    // ignore if main window is not ready yet
  }
}

/**
 * Ask the main window to force-reload lyrics for its current track and push fresh state.
 * Unlike `requestLyricsSync`, IPC errors propagate so the caller can roll back retry UI.
 * Resolves to `false` outside Tauri where no cross-window reload is performed.
 */
export async function retryLyricsSync(): Promise<boolean> {
  if (!isTauriRuntime()) return false;
  await emitTo('main', 'lyrics://request-sync', { forceReload: true });
  return true;
}

export interface LyricsSyncRequestPayload {
  forceReload?: boolean;
}

export async function listenLyricsSyncRequest(
  handler: (payload: LyricsSyncRequestPayload) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<LyricsSyncRequestPayload>('lyrics://request-sync', (ev) =>
    handler(ev.payload ?? {})
  );
}

export async function listenLyricsWindowState(
  handler: (event: LyricsWindowState) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<LyricsWindowState>('lyrics://window-state', (ev) => handler(ev.payload));
}

export async function listenLyricsUnlockHover(
  handler: (event: LyricsUnlockHoverEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<LyricsUnlockHoverEvent>('lyrics://unlock-hover', (ev) => handler(ev.payload));
}

export async function listenLyricsTextHover(
  handler: (event: LyricsUnlockHoverEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<LyricsUnlockHoverEvent>('lyrics://text-hover', (ev) => handler(ev.payload));
}

export async function listenMiniWindowState(
  handler: (event: MiniWindowState) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<MiniWindowState>('mini://window-state', (ev) => handler(ev.payload));
}

export async function listenNativePrefsChanged(
  handler: (event: NativePrefs) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<NativePrefs>('native://prefs-changed', (ev) => handler(ev.payload));
}

export async function windowShowMain(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    await invoke<void>('window_show_main', {});
  } catch {
    // ignore
  }
}

export async function openMainLyricsSettings(): Promise<void> {
  if (!isTauriRuntime()) {
    if (typeof BroadcastChannel !== 'undefined') {
      const ch = new BroadcastChannel(LYRICS_CHANNEL_NAME);
      ch.postMessage({ type: 'open-lyrics-settings' });
      ch.close();
    }
    return;
  }
  await windowShowMain();
  try {
    await emitTo('main', 'app://open-lyrics-settings', {});
  } catch {
    // ignore if main window is not ready yet
  }
}

export async function listenOpenLyricsSettings(handler: () => void): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    if (typeof BroadcastChannel === 'undefined') return () => {};
    const ch = new BroadcastChannel(LYRICS_CHANNEL_NAME);
    ch.onmessage = (ev) => {
      if (ev.data?.type === 'open-lyrics-settings') handler();
    };
    return () => ch.close();
  }
  return listen('app://open-lyrics-settings', () => handler());
}

export async function listenMediaSeek(handler: (positionSec: number) => void): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<number>('native://media-seek', (ev) => {
    if (typeof ev.payload === 'number') handler(ev.payload);
  });
}

export async function listenMediaSeekBy(handler: (deltaSec: number) => void): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<number>('native://media-seek-by', (ev) => {
    if (typeof ev.payload === 'number') handler(ev.payload);
  });
}

export async function listenMediaVolume(handler: (volume: number) => void): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<number>('native://media-volume', (ev) => {
    if (typeof ev.payload === 'number') handler(ev.payload);
  });
}

export async function listenShortcutStatus(
  handler: (failed: string[]) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<string[]>('native://shortcut-status', (ev) => {
    if (Array.isArray(ev.payload)) handler(ev.payload);
  });
}

export async function listenMediaKey(
  handler: (action: MediaKeyAction) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<MediaKeyEvent | MediaKeyAction>('native://media-key', (ev) => {
    const p = ev.payload;
    if (typeof p === 'string') {
      handler(p);
    } else if (p && typeof p === 'object' && typeof p.action === 'string') {
      handler(p.action);
    }
  });
}

// --- Native Playback Session Persistence ---

const PREVIEW_PLAYBACK_STATE_KEY = 'flaretune:desktop:playback-store:v1';

export async function playbackStateLoad(): Promise<PersistedPlaybackStore> {
  if (!isTauriRuntime()) {
    try {
      const raw = localStorage.getItem(PREVIEW_PLAYBACK_STATE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw) as Partial<PersistedPlaybackStore>;
        if (parsed && typeof parsed === 'object') {
          return {
            version: typeof parsed.version === 'number' ? parsed.version : 1,
            deviceId: typeof parsed.deviceId === 'string' ? parsed.deviceId : null,
            activeAccountKey:
              typeof parsed.activeAccountKey === 'string' ? parsed.activeAccountKey : null,
            prefs: parsed.prefs && typeof parsed.prefs === 'object' ? parsed.prefs : {},
            accounts: parsed.accounts && typeof parsed.accounts === 'object' ? parsed.accounts : {},
          };
        }
      }
    } catch {
      // ignore storage errors
    }
    return { version: 1, prefs: {}, accounts: {} };
  }
  return safeInvoke<PersistedPlaybackStore>('playback_state_load');
}

export async function playbackStateSave(state: PersistedPlaybackStore): Promise<void> {
  if (!isTauriRuntime()) {
    try {
      localStorage.setItem(PREVIEW_PLAYBACK_STATE_KEY, JSON.stringify(state));
    } catch {
      // ignore storage errors
    }
    return;
  }
  await safeInvoke<void>('playback_state_save', { state });
}

// --- Windows Tier-2 Updater Commands ---

export type InstallKind = 'installer' | 'portable';

export interface UpdaterInfo {
  installKind: InstallKind;
}

export interface UpdaterDownloadRequest {
  version: string;
  kind: InstallKind;
  fileName: string;
  sha256: string;
  url?: string;
  sourceUrl?: string;
}

export interface UpdaterDownloadResponse {
  version: string;
  kind: InstallKind;
  fileName: string;
  sha256: string;
  size: number;
}

export interface UpdaterProgressEvent {
  stage: 'downloading' | 'verifying' | 'extracting' | 'ready' | 'installing' | 'failed';
  loaded: number;
  total: number | null;
}

export async function updaterGetInfo(): Promise<UpdaterInfo> {
  if (!isTauriRuntime()) {
    return { installKind: 'installer' };
  }
  return safeInvoke<UpdaterInfo>('updater_get_info');
}

export async function updaterDownloadUpdate(
  request: UpdaterDownloadRequest
): Promise<UpdaterDownloadResponse> {
  return safeInvoke<UpdaterDownloadResponse>('updater_download_update', { request });
}

export async function updaterInstallUpdate(): Promise<void> {
  return safeInvoke<void>('updater_install_update');
}

export async function listenUpdaterProgress(
  handler: (event: UpdaterProgressEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) return () => {};
  return listen<UpdaterProgressEvent>('updater://progress', (ev) => {
    if (ev.payload) handler(ev.payload);
  });
}
