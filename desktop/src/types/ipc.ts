export type AudioQuality = 'standard' | 'high' | 'lossless';

export interface IpcError {
  code: string;
  message: string;
  status?: number;
}

export interface SessionUser {
  accountId: string;
  username: string;
  displayName: string;
  role: 'admin' | 'member';
  uiLanguage?: string | null;
  avatarUrl: string | null;
}

export interface SessionState {
  baseUrl: string | null;
  authenticated: boolean;
  mustChangePassword: boolean;
  user: SessionUser | null;
}

export interface TrackCapabilities {
  stream: boolean;
  seek: boolean;
  cacheable: boolean;
  offline: boolean;
}

export interface TrackAvailability {
  status: 'available' | 'source_disabled' | 'auth_expired' | 'temporarily_unavailable' | 'deleted';
  reason: string | null;
}

export interface TrackArtistRef {
  id: string;
  name: string;
  source?: string;
}

export interface UnifiedTrack {
  id: string;
  mediaType: 'audio' | 'video';
  source: string;
  recordingVersion: string;
  title: string;
  displayTitle?: string;
  artist: string;
  album: string;
  artistId: string | null;
  albumId: string | null;
  artists?: TrackArtistRef[];
  trackNumber: number | null;
  discNumber: number | null;
  duration: number | null;
  mimeType?: string;
  fileSize: number | null;
  trackGainDb: number | null;
  trackPeak: number | null;
  updatedAt: string | null;
  language: string | null;
  coverUrl: string | null;
  mediaUrl: string;
  capabilities: TrackCapabilities;
  availability: TrackAvailability;
  cataloged?: boolean;
}

export interface UnifiedArtist {
  id: string;
  source: string;
  sourceId: string;
  name: string;
  coverUrl: string | null;
  thumbnailUrl?: string | null;
  isGroup?: boolean;
  merged?: boolean;
  sources?: string[];
  aliases?: string[];
  trackCount?: number | null;
  albumCount?: number | null;
}

export interface UnifiedAlbum {
  id: string;
  source: string;
  sourceId: string;
  title: string;
  artist: string;
  artistId: string | null;
  year: number | null;
  coverUrl: string | null;
  trackCount?: number | null;
  language?: string | null;
}

export interface SourceWarning {
  source: string;
  code: string;
  message?: string;
  reason?: string;
}

export interface TrackListResponse {
  tracks: UnifiedTrack[];
  nextCursor: string | null;
}

export interface ArtistListResponse {
  artists: UnifiedArtist[];
  nextCursor: string | null;
}

export interface AlbumListResponse {
  albums: UnifiedAlbum[];
  nextCursor: string | null;
}

export interface SearchResponse {
  tracks: UnifiedTrack[];
  artists: UnifiedArtist[];
  albums: UnifiedAlbum[];
  nextCursor: string | null;
  sourceWarnings: SourceWarning[];
}

// --- Sources & Account Library Pins ---

export interface SourceInfo {
  id: string;
  displayName: string;
  isExternal: boolean;
  status: string;
  connected: boolean;
}

export interface SourcesResponse {
  sources: SourceInfo[];
}

export interface LibraryPinItem {
  kind: 'artist' | 'album';
  id: string;
  source?: string | null;
  name?: string | null;
  title?: string | null;
  artist?: string | null;
  coverUrl?: string | null;
  pinnedAt?: string | null;
}

export interface AccountLibraryResponse {
  revision: number;
  updatedAt: string | number | null;
  items: LibraryPinItem[];
}

// --- Playlists & Favorites ---

export type PlaylistKind = 'favorite' | 'normal' | string;

export interface PlaylistSummary {
  id: string;
  kind: PlaylistKind;
  name: string;
  description?: string | null;
  revision: number;
  songCount: number;
  coverUrl?: string | null;
  customCoverUrl?: string | null;
  previewCovers?: string[];
  coverUrls?: string[];
  createdAt?: string | number | null;
  updatedAt?: string | number | null;
}

export interface PlaylistDetail extends PlaylistSummary {
  tracks: UnifiedTrack[];
}

export interface PlaylistListResponse {
  playlists: PlaylistSummary[];
}

export interface PlaylistDetailResponse {
  playlist: PlaylistDetail;
}

export interface PlaylistMutationResponse {
  outcome?: string;
  playlist: PlaylistDetail;
  addedTrackIds?: string[];
  noopTrackIds?: string[];
}

export interface PlaylistDeleteResponse {
  outcome?: string;
  deletedPlaylistId: string | null;
}

export interface FavoriteToggleResponse {
  favorite: boolean;
  playlist: PlaylistDetail;
}

// --- Artist & Album Detail & Artist Groups ---

export interface ArtistPhotoInfo {
  url: string | null;
  source?: string | null;
  status?: string | null;
  updatedAt?: string | null;
}

export interface ArtistMemberRef {
  id: string;
  source: string;
  sourceId?: string;
  name: string;
  coverUrl?: string | null;
}

export interface ArtistDetailResponse {
  id: string;
  source?: string;
  name: string;
  coverUrl: string | null;
  photo?: ArtistPhotoInfo | null;
  aliases?: string[];
  sources?: string[];
  members?: ArtistMemberRef[];
  canonicalArtistId?: string | null;
  tracks: UnifiedTrack[];
  albums: UnifiedAlbum[];
  nextCursor: string | null;
}

export interface AlbumDetailResponse {
  id: string;
  source?: string;
  title: string;
  artist: string;
  artistId: string | null;
  year: number | null;
  coverUrl: string | null;
  tracks: UnifiedTrack[];
  nextCursor: string | null;
}

export interface ArtistGroup {
  id: string;
  name: string;
  aliases: string[];
  members: ArtistMemberRef[];
  coverUrl?: string | null;
  updatedAt?: string | null;
}

export interface ArtistGroupListResponse {
  revision: number;
  groups: ArtistGroup[];
}

export interface ArtistGroupCandidate {
  id: string;
  source: string;
  name: string;
  coverUrl?: string | null;
  groupId?: string | null;
  groupName?: string | null;
}

export interface ArtistGroupCandidatesResponse {
  revision?: number;
  candidates: ArtistGroupCandidate[];
}

export interface ArtistGroupMutationResponse {
  revision: number;
  group: ArtistGroup | null;
  dissolved?: boolean;
  groupId?: string;
}

// --- Admission, Listen Events, History, Checkpoint, Preferences ---

export interface AdmitTrackResponse {
  trackIds: string[];
  admitted: string[];
  alreadyAdmitted: string[];
}

export type PlayEventMode = 'manual' | 'auto' | 'repeat';
export type PlayOriginKind = 'artist' | 'playlist' | 'album';

export interface PlayEventInput {
  eventId: string;
  trackId: string;
  playedAt: number; // ms epoch
  mode?: PlayEventMode;
  originKind?: PlayOriginKind;
  originId?: string;
}

export interface RecordListenResponse {
  recorded: number;
  historyRevision: number;
  acceptedEventIds: string[];
  deferredEventIds: string[];
  rejectedEventIds: string[];
}

export interface HistoryTrackItem extends UnifiedTrack {
  playedAt?: number | string | null;
  playCount?: number;
}

export interface HistoryArtistItem {
  id: string;
  name: string;
  source?: string;
  coverUrl?: string | null;
  playedAt?: string | null;
}

export interface HistoryCollectionItem {
  kind: 'album' | 'playlist';
  id: string;
  title?: string;
  name?: string;
  artist?: string | null;
  coverUrl?: string | null;
  playedAt?: string | null;
}

export interface HistoryResponse {
  revision: number;
  tracks: HistoryTrackItem[];
  artists: HistoryArtistItem[];
  collections: HistoryCollectionItem[];
}

export interface PlayStatsTrackItem extends UnifiedTrack {
  playCount: number;
  lastPlayedAt?: number | string | null;
}

export interface PlayStatsResponse {
  tracks: PlayStatsTrackItem[];
  totalUniqueSongs?: number;
  totalPlays?: number;
}

export type HistoryClearKind = 'track' | 'artist' | 'album' | 'playlist' | 'collection' | 'all';

export interface PlaybackCheckpointSummary {
  revision: number;
  updatedAt: number | string | null;
  trackId: string;
  positionSec: number;
  deviceId: string;
  deviceLabel: string;
}

export interface PlaybackCheckpoint extends PlaybackCheckpointSummary {
  queueTrackIds: string[];
  queueIndex: number;
  track?: UnifiedTrack | null;
  queueTracks?: UnifiedTrack[];
  unavailableTrackIds?: string[];
}

export interface PlaybackCheckpointResponse {
  checkpoint: PlaybackCheckpoint | null;
}

export type SongClickAction = 'insert' | 'replace';

export interface ListeningPreferences {
  songClickAction: SongClickAction;
  showLyricInterludes: boolean;
}

export interface ListeningPreferencesResponse {
  preferences: ListeningPreferences;
}

// --- Lyrics & Lyrics Workbench ---

export interface LyricWord {
  text: string;
  startTime: number; // 秒
  endTime: number;   // 秒
}

export interface LyricLine {
  time?: number;     // 秒
  endTime?: number;  // 秒
  text: string;
  tlyric?: string;
  words?: LyricWord[];
}

export interface LyricInterlude {
  time: number;      // 秒
  endTime: number;   // 秒
}

export type LyricSyncMode = 'word' | 'line' | 'none';
export type LyricTranslationState = 'ready' | 'pending' | 'failed' | 'not_needed' | 'unavailable';

export interface LyricTranslation {
  supported: boolean;
  state: LyricTranslationState;
  lines?: string[];  // 与 LyricsResponse.lines 索引 1:1 对齐
  language?: string;
}

export interface LyricsResponse {
  version: number;   // 2
  status: 'ready' | 'not_found' | 'not_needed';
  reason?: string;   // 如 "instrumental"
  source: string | null;
  sourceId?: string;
  format: 'krc' | 'lyricsfile' | 'lrc' | 'plain' | null;
  syncMode: LyricSyncMode;
  revision?: number;
  recordingVersion?: string;
  etag?: string | null;
  resultRef?: string;
  offsetMs?: number;
  lrc?: string;
  lines: LyricLine[];
  interludes?: LyricInterlude[];
  translation: LyricTranslation;
  translationAvailable?: boolean;
  translationState?: LyricTranslationState;
  translationLanguage?: string;
}

export interface LyricsWorkspaceResponse {
  trackId?: string;
  revision: number;
  recordingVersion: string;
  etag: string | null;
  offsetMs: number;
  lyrics?: LyricsResponse | null;
}

export interface LyricsCandidate {
  source: string;
  providerLyricId: string;
  title?: string;
  artist?: string | null;
  album?: string | null;
  matchedTitle?: string | null;
  matchedArtist?: string | null;
  matchedAlbum?: string | null;
  durationSec?: number | null;
  score?: number | null;
  hasWordSync?: boolean;
  hasTranslation?: boolean;
}

export interface LyricsCandidatesResponse {
  candidates: LyricsCandidate[];
  warnings?: SourceWarning[];
  truncated?: boolean;
}

export interface LyricsPreviewResult {
  source: string;
  providerLyricId: string;
  ranking?:
    | number
    | {
        total?: number;
        score?: number;
        version?: number;
        sync?: number;
        translation?: number;
        durationDelta?: number | null;
        versionEvidence?: string;
      };
  syncMode?: LyricSyncMode;
  format?: string | null;
  lines?: LyricLine[];
  interludes?: LyricInterlude[];
  translation?: LyricTranslation | null;
  lyrics?: {
    syncMode?: LyricSyncMode;
    format?: string | null;
    lines?: LyricLine[];
    interludes?: LyricInterlude[];
    translation?: LyricTranslation | null;
  } | null;
  error?: string | null;
}

// --- Catalog Edit & Artist Photos ---

export interface CatalogArtistCredit {
  id?: string;
  keepIndex?: number;
}

export interface CatalogEntityCandidate {
  id: string;
  name: string;
  subtitle?: string | null;
  source?: string;
  keepIndex?: number;
}

export interface CatalogTrackDetail {
  id: string;
  title: string;
  artist?: string;
  album?: string;
  language?: string | null;
  updatedAt: string;
  source?: string | null;
  cataloged?: boolean;
  coverUrl?: string | null;
  customCover?: boolean;
  artists?: Array<{ id?: string | null; name: string; source?: string | null }>;
  artistId?: string | null;
  albumId?: string | null;
}

export interface CatalogArtistDetail {
  id: string;
  originalName: string;
  displayName?: string | null;
  updatedAt: string;
  source?: string | null;
}

export interface ArtistPhotoAttribution {
  credit?: string | null;
  license?: string | null;
  licenseUrl?: string | null;
  pageUrl?: string | null;
  source?: string | null;
}

export interface ArtistPhoto {
  url: string;
  source?: string | null;
  credit?: string | null;
  license?: string | null;
  licenseUrl?: string | null;
  pageUrl?: string | null;
  width?: number | null;
  height?: number | null;
  attribution?: ArtistPhotoAttribution | null;
}

export interface ArtistPhotoWorkspace {
  revision: number;
  managed: boolean;
  photo: ArtistPhoto | null;
  mode?: 'manual' | 'automatic' | null;
}

export interface ArtistPhotoCandidate {
  id?: string;
  url: string;
  source?: string | null;
  width?: number | null;
  height?: number | null;
  credit?: string | null;
  license?: string | null;
  licenseUrl?: string | null;
  pageUrl?: string | null;
  albumTitle?: string | null;
  entityId?: string | null;
  entityName?: string | null;
  albumRef?: string | null;
  attribution?: ArtistPhotoAttribution | null;
}

export interface ArtistPhotoAutomaticResult extends ArtistPhotoWorkspace {
  outcome: 'updated' | 'unchanged' | 'no_match';
}

export interface LyricsPreviewResponse {
  results: LyricsPreviewResult[];
  truncated?: boolean;
  targetLanguage?: string | null;
}

// --- Events ---

export type PlaybackStatus = 'idle' | 'loading' | 'playing' | 'paused' | 'ended' | 'error';

export interface AudioStateEvent {
  status: PlaybackStatus;
  track: UnifiedTrack | null;
  positionSec: number;
  durationSec: number;
  bufferedSec: number;
  volume: number;             // 0.0..1.0
  crossfadeMs: number;
  replayGainEnabled: boolean;
  appliedGainDb: number;      // 实际生效增益（含 ReplayGain + 防削波）
  quality: AudioQuality;
  error?: IpcError | null;
  timestampMs: number;        // 单调或 Epoch 毫秒，供前端插值平滑进度条/逐字歌词
}

export interface AudioFftEvent {
  bins: number[];             // 固定长度 64，对数频率分桶，归一化到 0.0..1.0
  bass: number;               // 低频能量 (20-250Hz), 0.0..1.0
  mid: number;                // 中频能量 (250-2000Hz), 0.0..1.0
  treble: number;             // 高频能量 (2000-16000Hz), 0.0..1.0
  rms: number;                // 总响度 RMS, 0.0..1.0
  beat: number;               // 瞬态节拍脉冲强度, 0.0..1.0（供光晕呼吸/星尘脉冲）
  timestampMs: number;
}

export interface LyricsSyncEvent {
  trackId: string | null;
  title: string;
  artist: string;
  coverUrl?: string | null;
  durationSec?: number;
  isPlaying: boolean;
  syncMode: LyricSyncMode;
  lineIndex: number;          // -1 表示尚无激活行
  text: string;
  translation: string | null;
  nextText: string | null;
  nextNextText?: string | null;
  lineProgress: number;       // 0.0..1.0
  activeWordIndex: number;    // -1 表示非逐字模式或未命中词
  wordProgress: number;       // 0.0..1.0
  words?: LyricWord[];
  isInterlude: boolean;
  interludeKind?: 'intro' | 'between-lines' | null;
  interludeProgress: number;  // 0.0..1.0
  // Event-driven 60fps local rAF interpolation metadata
  positionSec?: number;
  timestampMs?: number;
  lineStartSec?: number | null;
  lineEndSec?: number | null;
  interludeStartSec?: number | null;
  interludeEndSec?: number | null;
  lyricsStatus?: 'ready' | 'not_found' | 'not_needed' | 'loading' | 'error';
  lyricsReason?: string | null;
}

export interface LyricsWindowState {
  visible: boolean;
  clickThrough: boolean;
}

export interface LyricsUnlockHoverEvent {
  hovered: boolean;
}

export interface LyricsHitRect {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface MiniWindowState {
  visible: boolean;
  expanded: boolean;
}

export interface NativePrefs {
  closeToTray: boolean;
  autoHideFullscreen: boolean;
}

export interface StorageInfo {
  isPortable: boolean;
  dataDir: string;
  audioCacheBytes: number;
  audioCacheLimitBytes: number;
}

export interface AudioCacheStats {
  totalBytes: number;
  entryCount: number;
  limitBytes: number;
}

export interface PersistedPlaybackPrefs {
  playMode?: string | null;
  volume?: number | null;
  muted?: boolean | null;
  prevVolume?: number | null;
  quality?: string | null;
  crossfadeMs?: number | null;
  replayGainEnabled?: boolean | null;
}

export interface PersistedCheckpointReceipt {
  revision: number;
  fingerprint?: string | null;
  locallyClaimed: boolean;
}

export interface PersistedAccountPlayback {
  queue: UnifiedTrack[];
  queueIndex: number;
  trackId?: string | null;
  positionSec: number;
  updatedAt: number;
  appliedCheckpoint?: PersistedCheckpointReceipt | null;
}

export interface PersistedPlaybackStore {
  version: number;
  deviceId?: string | null;
  activeAccountKey?: string | null;
  prefs: PersistedPlaybackPrefs;
  accounts: Record<string, PersistedAccountPlayback>;
}
