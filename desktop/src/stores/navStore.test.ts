import { beforeEach, describe, expect, it } from 'vitest';
import { getMountKey, getRouteKey, useNavStore } from './navStore';

describe('navStore mount keys and viewStates', () => {
  beforeEach(() => {
    useNavStore.getState().reset();
  });

  it('keeps mountKey stable across subView switches while routeKey stays distinct', () => {
    const overview = { kind: 'artist' as const, artistId: 'art_1', source: 'local', subView: 'overview' as const };
    const songs = { kind: 'artist' as const, artistId: 'art_1', source: 'local', subView: 'songs' as const };

    expect(getMountKey(overview)).toBe('artist:art_1:local');
    expect(getMountKey(songs)).toBe('artist:art_1:local');
    expect(getRouteKey(overview)).not.toBe(getRouteKey(songs));

    expect(getMountKey({ kind: 'discover', subView: 'overview' })).toBe('discover');
    expect(getMountKey({ kind: 'discover', subView: 'songs' })).toBe('discover');
    expect(getMountKey({ kind: 'search', subView: 'overview' })).toBe('search');
    expect(getMountKey({ kind: 'search', subView: 'artists' })).toBe('search');
  });

  it('merges and preserves route viewStates and marks returningToCached on goBack', () => {
    const nav = useNavStore.getState();
    nav.saveViewState('artist:art_1:', { sortBy: 'title', sourceFilter: 'local' });
    nav.saveViewState('artist:art_1:', { searchQuery: 'abc' });

    expect(useNavStore.getState().viewStates['artist:art_1:']).toEqual({
      sortBy: 'title',
      sourceFilter: 'local',
      searchQuery: 'abc',
    });

    nav.openArtist('art_1', null, 'overview');
    nav.saveScrollPosition('artist:art_1::overview', 240);
    nav.openAlbum('alb_1');
    nav.goBack();

    const after = useNavStore.getState();
    expect(after.route.kind).toBe('artist');
    expect(after.returningToCached).toBe(true);
    expect(after.scrollPositions['artist:art_1::overview']).toBe(240);
  });

  it('clears viewStates and scrollPositions on reset', () => {
    const nav = useNavStore.getState();
    nav.saveScrollPosition('discover:overview', 120);
    nav.saveViewState('discover', { artistFilter: 'jay' });
    nav.reset();

    const after = useNavStore.getState();
    expect(after.scrollPositions).toEqual({});
    expect(after.viewStates).toEqual({});
  });
});
