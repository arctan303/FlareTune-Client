import { isTrackPlayable } from './media';
import type {
  HistoryArtistItem,
  HistoryCollectionItem,
  HistoryTrackItem,
} from '../types/ipc';

const HOUR_MS = 3_600_000;
const WINDOW_MS = 30 * 24 * HOUR_MS;
const MAX_ITEMS = 27;
const MAX_PLAYLISTS = 5;
const MAX_ARTISTS = 4;

/**
 * Optional server-provided history ranking fields.
 * Rust `api_get_history` forwards raw JSON from `/api/account/history`,
 * while `types/ipc.ts` does not yet declare these optional fields.
 */
interface HistoryRankingFields {
  playedAt?: number | string | null;
  playCount?: number;
  lastManualAt?: number | string | null;
  manualCount?: number;
  lastEventId?: string | null;
}

export type ContinueListeningEntry =
  | { kind: 'track'; key: string; track: HistoryTrackItem }
  | { kind: 'playlist'; key: string; collection: HistoryCollectionItem }
  | { kind: 'artist'; key: string; artist: HistoryArtistItem };

export interface ContinueListeningInput {
  tracks?: HistoryTrackItem[];
  collections?: HistoryCollectionItem[];
  artists?: HistoryArtistItem[];
  playlistIds?: Set<string>;
}

export function parseHistoryTimestamp(value: number | string | null | undefined): number {
  if (typeof value === 'number') return Number.isFinite(value) ? value : 0;
  if (typeof value === 'string') {
    const asNum = Number(value);
    if (Number.isFinite(asNum)) return asNum;
    const parsed = Date.parse(value);
    return Number.isFinite(parsed) ? parsed : 0;
  }
  return 0;
}

function getFields(item: object): HistoryRankingFields {
  return item as HistoryRankingFields;
}

function hasRecentManual(item: HistoryRankingFields, cutoff: number): boolean {
  const lastManualAt = parseHistoryTimestamp(item.lastManualAt);
  return lastManualAt > 0 && lastManualAt >= cutoff;
}

function computeScore(item: HistoryRankingFields, cutoff: number): number {
  const base = hasRecentManual(item, cutoff)
    ? parseHistoryTimestamp(item.lastManualAt)
    : parseHistoryTimestamp(item.playedAt);
  const playCount = Math.max(1, Number(item.playCount) || 1);
  return base + HOUR_MS * Math.min(3, Math.log2(playCount));
}

function compareByPriority(a: { id: string } & HistoryRankingFields, b: { id: string } & HistoryRankingFields, cutoff: number): number {
  const manualDiff = Number(hasRecentManual(b, cutoff)) - Number(hasRecentManual(a, cutoff));
  if (manualDiff !== 0) return manualDiff;
  const scoreDiff = computeScore(b, cutoff) - computeScore(a, cutoff);
  if (scoreDiff !== 0) return scoreDiff;
  return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
}

/**
 * Compute the Continue Listening mix aligned with Web (`continueListening.js`)
 * and Android (`ContinueListeningMix.kt`):
 * - 30-day recency window
 * - manual play priority + play-count bonus `min(3, log2(max(1, playCount))) * 1h`
 * - revisited (`manualCount >= 2 && lastManualAt >= cutoff`) playlists (<=5, existing non-empty only)
 *   and artists (<=4); no albums
 * - same-event dedupe (`lastEventId`), entry points take precedence over tracks
 * - interleave `[song, song, playlist, song, artist]`, capped at 27 items
 */
export function buildContinueListening(
  {
    tracks = [],
    collections = [],
    artists = [],
    playlistIds = new Set<string>(),
  }: ContinueListeningInput,
  now = Date.now()
): ContinueListeningEntry[] {
  const cutoff = now - WINDOW_MS;
  const isRecent = (item: { id?: string } & HistoryRankingFields) =>
    Boolean(item?.id) && parseHistoryTimestamp(item.playedAt) >= cutoff;
  const isRevisited = (item: { id?: string } & HistoryRankingFields) =>
    isRecent(item) && hasRecentManual(item, cutoff) && (Number(item.manualCount) || 0) >= 2;

  const events = new Set<string>();
  const seen = new Set<string>();
  const songEntries: Extract<ContinueListeningEntry, { kind: 'track' }>[] = [];
  const playlistEntries: Extract<ContinueListeningEntry, { kind: 'playlist' }>[] = [];
  const artistEntries: Extract<ContinueListeningEntry, { kind: 'artist' }>[] = [];

  const canAdd = (key: string, eventId: string | null | undefined, length: number, limit: number) => {
    if (length >= limit || seen.has(key)) return false;
    if (eventId && events.has(eventId)) return false;
    if (eventId) events.add(eventId);
    seen.add(key);
    return true;
  };

  type EntryCandidate =
    | { kind: 'playlist'; id: string; item: HistoryCollectionItem; meta: HistoryRankingFields }
    | { kind: 'artist'; id: string; item: HistoryArtistItem; meta: HistoryRankingFields };

  const candidates: EntryCandidate[] = [
    ...collections
      .filter(
        (item) =>
          item.kind === 'playlist' &&
          playlistIds.has(String(item.id)) &&
          isRevisited(getFields(item))
      )
      .map((item) => ({ kind: 'playlist' as const, id: item.id, item, meta: getFields(item) })),
    ...artists
      .filter((item) => isRevisited(getFields(item)))
      .map((item) => ({ kind: 'artist' as const, id: item.id, item, meta: getFields(item) })),
  ].sort((a, b) => compareByPriority({ id: a.id, ...a.meta }, { id: b.id, ...b.meta }, cutoff));

  for (const candidate of candidates) {
    if (candidate.kind === 'artist') {
      const key = `artist:${candidate.id}`;
      if (canAdd(key, candidate.meta.lastEventId, artistEntries.length, MAX_ARTISTS)) {
        artistEntries.push({ kind: 'artist', key, artist: candidate.item });
      }
    } else {
      const key = `playlist:${candidate.id}`;
      if (canAdd(key, candidate.meta.lastEventId, playlistEntries.length, MAX_PLAYLISTS)) {
        playlistEntries.push({ kind: 'playlist', key, collection: candidate.item });
      }
    }
  }

  const songLimit = MAX_ITEMS - playlistEntries.length - artistEntries.length;
  const recentPlayableTracks = tracks
    .filter((item) => isRecent(getFields(item)) && isTrackPlayable(item))
    .sort((a, b) => compareByPriority({ id: a.id, ...getFields(a) }, { id: b.id, ...getFields(b) }, cutoff));

  for (const track of recentPlayableTracks) {
    const meta = getFields(track);
    const key = `track:${track.id}`;
    if (canAdd(key, meta.lastEventId, songEntries.length, songLimit)) {
      songEntries.push({ kind: 'track', key, track });
    }
  }

  const cards: ContinueListeningEntry[] = [];
  const queues: ContinueListeningEntry[][] = [
    songEntries,
    songEntries,
    playlistEntries,
    songEntries,
    artistEntries,
  ];

  while (
    cards.length < MAX_ITEMS &&
    (songEntries.length > 0 || playlistEntries.length > 0 || artistEntries.length > 0)
  ) {
    for (const queue of queues) {
      if (queue.length > 0 && cards.length < MAX_ITEMS) {
        const next = queue.shift();
        if (next) cards.push(next);
      }
    }
  }

  return cards;
}
