import { describe, expect, it } from 'vitest';
import type {
  HistoryArtistItem,
  HistoryCollectionItem,
  HistoryTrackItem,
} from '../types/ipc';
import { buildContinueListening } from './continueListening';

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
const NOW = Date.UTC(2027, 0, 1, 12, 0, 0);

function makeTrack(
  id: string,
  extra: Partial<HistoryTrackItem> & {
    lastManualAt?: number | string | null;
    manualCount?: number;
    lastEventId?: string | null;
  } = {}
): HistoryTrackItem {
  return {
    id,
    title: id,
    displayTitle: id,
    artist: 'Artist',
    source: 'local',
    playedAt: NOW - HOUR,
    availability: { status: 'available' },
    ...extra,
  } as HistoryTrackItem;
}

function makePlaylist(
  id: string,
  extra: Partial<Omit<HistoryCollectionItem, 'playedAt'>> & {
    playedAt?: number | string | null;
    playCount?: number;
    lastManualAt?: number | string | null;
    manualCount?: number;
    lastEventId?: string | null;
  } = {}
): HistoryCollectionItem {
  return {
    kind: 'playlist',
    id,
    name: id,
    playedAt: new Date(NOW - HOUR).toISOString(),
    ...extra,
  } as HistoryCollectionItem;
}

function makeArtist(
  id: string,
  extra: Partial<Omit<HistoryArtistItem, 'playedAt'>> & {
    playedAt?: number | string | null;
    playCount?: number;
    lastManualAt?: number | string | null;
    manualCount?: number;
    lastEventId?: string | null;
  } = {}
): HistoryArtistItem {
  return {
    id,
    name: id,
    source: 'local',
    playedAt: new Date(NOW - HOUR).toISOString(),
    ...extra,
  } as HistoryArtistItem;
}

describe('buildContinueListening', () => {
  it('excludes items older than 30 days and unplayable tracks', () => {
    const result = buildContinueListening(
      {
        tracks: [
          makeTrack('fresh', { playedAt: NOW - 29 * DAY }),
          makeTrack('stale', { playedAt: NOW - 31 * DAY }),
          makeTrack('disabled', {
            playedAt: NOW - HOUR,
            availability: { status: 'source_disabled', reason: null },
          }),
        ],
      },
      NOW
    );

    expect(result.map((item) => item.key)).toEqual(['track:fresh']);
  });

  it('prioritizes manual plays over auto plays and applies play-count bonus capped at 3h', () => {
    const result = buildContinueListening(
      {
        tracks: [
          makeTrack('auto-new', { playedAt: NOW - 5 * 60_000, playCount: 100 }),
          makeTrack('manual-low', {
            playedAt: NOW - 4 * HOUR,
            lastManualAt: NOW - 4 * HOUR,
            playCount: 1,
          }),
          makeTrack('manual-bonus', {
            playedAt: NOW - 5 * HOUR,
            lastManualAt: NOW - 5 * HOUR,
            playCount: 8, // +3h bonus => effective -2h
          }),
        ],
      },
      NOW
    );

    expect(result.map((item) => item.key)).toEqual([
      'track:manual-bonus',
      'track:manual-low',
      'track:auto-new',
    ]);
  });

  it('includes revisited existing playlists (<=5) and artists (<=4), excludes albums and empty playlists', () => {
    const collections = [
      { kind: 'album' as const, id: 'alb-1', title: 'Album', playedAt: new Date(NOW - HOUR).toISOString() },
      ...Array.from({ length: 6 }, (_, i) =>
        makePlaylist(`pl-${i + 1}`, {
          playedAt: NOW - (i + 1) * 1000,
          lastManualAt: NOW - (i + 1) * 1000,
          manualCount: 2,
        })
      ),
      makePlaylist('pl-missing', {
        playedAt: NOW - 500,
        lastManualAt: NOW - 500,
        manualCount: 3,
      }),
      makePlaylist('pl-once', {
        playedAt: NOW - 500,
        lastManualAt: NOW - 500,
        manualCount: 1,
      }),
    ];
    const artists = Array.from({ length: 5 }, (_, i) =>
      makeArtist(`ar-${i + 1}`, {
        playedAt: NOW - (i + 1) * 1000,
        lastManualAt: NOW - (i + 1) * 1000,
        manualCount: 2,
      })
    );
    const tracks = Array.from({ length: 25 }, (_, i) =>
      makeTrack(`t-${i + 1}`, { playedAt: NOW - (i + 1) * 1000 })
    );
    const playlistIds = new Set(['pl-1', 'pl-2', 'pl-3', 'pl-4', 'pl-5', 'pl-6', 'pl-once']);

    const result = buildContinueListening({ tracks, collections, artists, playlistIds }, NOW);

    expect(result).toHaveLength(27);
    expect(result.filter((i) => i.kind === 'playlist')).toHaveLength(5);
    expect(result.filter((i) => i.kind === 'artist')).toHaveLength(4);
    expect(result.filter((i) => i.kind === 'track')).toHaveLength(18);
    expect(result.some((i) => i.key === 'playlist:pl-missing')).toBe(false);
    expect(result.some((i) => i.key === 'playlist:pl-once')).toBe(false);
  });

  it('dedupes by lastEventId with entry points taking precedence over tracks', () => {
    const result = buildContinueListening(
      {
        tracks: [
          makeTrack('t-same', { playedAt: NOW - HOUR, lastEventId: 'evt-1' }),
          makeTrack('t-other', { playedAt: NOW - 2 * HOUR, lastEventId: 'evt-2' }),
        ],
        collections: [
          makePlaylist('pl-same', {
            playedAt: NOW - HOUR,
            lastManualAt: NOW - HOUR,
            manualCount: 2,
            lastEventId: 'evt-1',
          }),
        ],
        playlistIds: new Set(['pl-same']),
      },
      NOW
    );

    expect(result.map((item) => item.key)).toEqual(['track:t-other', 'playlist:pl-same']);
  });

  it('interleaves in [song, song, playlist, song, artist] order', () => {
    const result = buildContinueListening(
      {
        tracks: [
          makeTrack('t1', { playedAt: NOW - 1000 }),
          makeTrack('t2', { playedAt: NOW - 2000 }),
          makeTrack('t3', { playedAt: NOW - 3000 }),
          makeTrack('t4', { playedAt: NOW - 4000 }),
        ],
        collections: [
          makePlaylist('p1', {
            playedAt: NOW - 1000,
            lastManualAt: NOW - 1000,
            manualCount: 2,
          }),
        ],
        artists: [
          makeArtist('a1', {
            playedAt: NOW - 1000,
            lastManualAt: NOW - 1000,
            manualCount: 2,
          }),
        ],
        playlistIds: new Set(['p1']),
      },
      NOW
    );

    expect(result.map((item) => item.key)).toEqual([
      'track:t1',
      'track:t2',
      'playlist:p1',
      'track:t3',
      'artist:a1',
      'track:t4',
    ]);
  });
});
