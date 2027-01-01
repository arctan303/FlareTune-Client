// @vitest-environment jsdom
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { UnifiedTrack } from '../../types/ipc';
import { TrackListHeader, TrackListRow } from './TrackListRow';

const sampleTrack: UnifiedTrack = {
  id: 'trk_1',
  mediaType: 'audio',
  source: 'r2',
  recordingVersion: 'v1',
  title: '青花瓷',
  artist: '周杰伦',
  album: '我很忙',
  artistId: 'art_1',
  albumId: 'alb_1',
  trackNumber: 1,
  discNumber: 1,
  duration: 240,
  fileSize: null,
  trackGainDb: null,
  trackPeak: null,
  updatedAt: null,
  language: 'zh',
  coverUrl: null,
  mediaUrl: '/api/media/trk_1',
  capabilities: { stream: true, seek: true, cacheable: true, offline: false },
  availability: { status: 'available', reason: null },
};

describe('TrackListHeader', () => {
  it('renders columns and invokes sort callbacks', async () => {
    const user = userEvent.setup();
    const onSortTitle = vi.fn();
    const onSortDuration = vi.fn();

    render(
      <TrackListHeader
        showIndex
        extraColumnLabel="播放次数"
        activeSort="title"
        onSortTitle={onSortTitle}
        onSortDuration={onSortDuration}
      />
    );

    expect(screen.getByText('#')).toBeInTheDocument();
    expect(screen.getByText('专辑')).toBeInTheDocument();
    expect(screen.getByText('播放次数')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /标题/ }));
    expect(onSortTitle).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole('button', { name: /时长/ }));
    expect(onSortDuration).toHaveBeenCalledTimes(1);
  });

  it('omits album column when hideAlbum is true', () => {
    render(<TrackListHeader showIndex hideAlbum />);
    expect(screen.queryByText('专辑')).not.toBeInTheDocument();
    expect(screen.getByText('标题')).toBeInTheDocument();
    expect(screen.getByText('时长')).toBeInTheDocument();
  });
});

describe('TrackListRow', () => {
  const toggleFavoriteMock = vi.fn().mockResolvedValue(true);
  const handleTrackClickMock = vi.fn().mockResolvedValue(undefined);
  const playNextInQueueMock = vi.fn();
  const openArtistMock = vi.fn();
  const openAlbumMock = vi.fn();

  beforeEach(() => {
    vi.clearAllMocks();
    usePlaylistStore.setState({
      favoriteIds: new Set<string>(),
      playlists: [],
      toggleFavorite: toggleFavoriteMock,
    });
    usePlayerStore.setState({
      track: null,
      status: 'idle',
      handleTrackClick: handleTrackClickMock,
      playNextInQueue: playNextInQueueMock,
    });
    useNavStore.setState({
      multiSelectActive: false,
      selectedTrackIds: [],
      openArtist: openArtistMock,
      openAlbum: openAlbumMock,
    });
  });

  it('renders table layout with clickable artist/album links and Kugou hover-replace 3 buttons', async () => {
    const user = userEvent.setup();
    render(
      <TrackListRow
        track={sampleTrack}
        layout="table"
        index={0}
        showIndex
      />
    );

    const artistBtn = screen.getByRole('button', { name: '周杰伦' });
    const albumBtns = screen.getAllByRole('button', { name: '我很忙' });
    expect(albumBtns.length).toBeGreaterThanOrEqual(1);

    await user.click(artistBtn);
    expect(openArtistMock).toHaveBeenCalledWith('art_1', 'r2');
    expect(handleTrackClickMock).not.toHaveBeenCalled();

    await user.click(albumBtns[0]);
    expect(openAlbumMock).toHaveBeenCalledWith('alb_1');
    expect(handleTrackClickMock).not.toHaveBeenCalled();

    const playNextBtn = screen.getByRole('button', { name: '下一首播放' });
    await user.click(playNextBtn);
    expect(playNextInQueueMock).toHaveBeenCalledWith(sampleTrack);
    expect(handleTrackClickMock).not.toHaveBeenCalled();

    const favButton = screen.getByRole('button', { name: '收藏' });
    await user.click(favButton);
    expect(toggleFavoriteMock).toHaveBeenCalledWith('trk_1');
    expect(handleTrackClickMock).not.toHaveBeenCalled();

    expect(screen.getByRole('button', { name: '青花瓷 更多操作' })).toBeInTheDocument();
  });

  it('passes null source when opening a grouped artist id', async () => {
    const user = userEvent.setup();
    render(
      <TrackListRow
        track={{ ...sampleTrack, artistId: 'art_grp_1' }}
        layout="compact"
      />
    );

    await user.click(screen.getByRole('button', { name: '周杰伦' }));
    expect(openArtistMock).toHaveBeenCalledWith('art_grp_1', null);
    expect(handleTrackClickMock).not.toHaveBeenCalled();
  });

  it('renders plain non-clickable artist/album text when target ids are missing', async () => {
    const user = userEvent.setup();
    render(
      <TrackListRow
        track={{ ...sampleTrack, artistId: null, albumId: null }}
        layout="table"
      />
    );

    expect(screen.queryByRole('button', { name: '周杰伦' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '我很忙' })).not.toBeInTheDocument();

    await user.click(screen.getByText('周杰伦'));
    expect(openArtistMock).not.toHaveBeenCalled();
    expect(handleTrackClickMock).toHaveBeenCalledTimes(1);

    await user.click(screen.getAllByText('我很忙')[0]);
    expect(openAlbumMock).not.toHaveBeenCalled();
    expect(handleTrackClickMock).toHaveBeenCalledTimes(2);
  });

  it('keeps artist/album non-clickable during multi-select mode', async () => {
    const user = userEvent.setup();
    const toggleSelectTrackMock = vi.fn();
    useNavStore.setState({
      multiSelectActive: true,
      selectedTrackIds: [],
      toggleSelectTrack: toggleSelectTrackMock,
    });

    render(<TrackListRow track={sampleTrack} layout="table" />);

    expect(screen.queryByRole('button', { name: '周杰伦' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '我很忙' })).not.toBeInTheDocument();

    await user.click(screen.getByText('周杰伦'));
    expect(openArtistMock).not.toHaveBeenCalled();
    expect(toggleSelectTrackMock).toHaveBeenCalledWith(sampleTrack);
  });

  it('keeps favorited star styled with rose-500 inside the hidden-at-rest hover overlay', () => {
    usePlaylistStore.setState({
      favoriteIds: new Set<string>(['trk_1']),
      toggleFavorite: toggleFavoriteMock,
    });

    render(
      <TrackListRow
        track={sampleTrack}
        layout="table"
        index={0}
        showIndex
        hideCover
        hideAlbum
      />
    );

    expect(screen.queryByRole('button', { name: '我很忙' })).not.toBeInTheDocument();
    const favButton = screen.getByRole('button', { name: '取消收藏' });
    expect(favButton.className).toContain('text-rose-500');
    // The parent hover overlay starts hidden (opacity-0) until row hover/focus
    expect(favButton.parentElement?.className).toContain('opacity-0');
  });

  it('keeps compact layout with unified hover-replace 3-button overlay', async () => {
    const user = userEvent.setup();
    render(<TrackListRow track={sampleTrack} index={0} showIndex />);

    const row = screen.getByRole('listitem', { name: '青花瓷' });
    expect(row.className).toContain('flex');
    expect(row.className).not.toContain('grid-cols-');

    const playNextBtn = screen.getByRole('button', { name: '下一首播放' });
    await user.click(playNextBtn);
    expect(playNextInQueueMock).toHaveBeenCalledWith(sampleTrack);
    expect(handleTrackClickMock).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '收藏' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '青花瓷 更多操作' })).toBeInTheDocument();
  });

  it('routes row clicks through handleTrackClick with origin while next button uses playNextInQueue', async () => {
    const user = userEvent.setup();
    const contextQueue = [sampleTrack];
    render(
      <TrackListRow
        track={sampleTrack}
        contextQueue={contextQueue}
        origin={{ kind: 'playlist', id: 'pl_1' }}
        index={0}
      />
    );

    await user.click(screen.getByRole('listitem', { name: '青花瓷' }));
    expect(handleTrackClickMock).toHaveBeenCalledWith(
      sampleTrack,
      contextQueue,
      { kind: 'playlist', id: 'pl_1' }
    );

    await user.click(screen.getByRole('button', { name: '下一首播放' }));
    expect(playNextInQueueMock).toHaveBeenCalledWith(sampleTrack);
    expect(handleTrackClickMock).toHaveBeenCalledTimes(1);
  });
});
