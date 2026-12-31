import { describe, expect, it } from 'vitest';
import * as ipc from './ipc';

describe('ipc browser preview mode', () => {
  it('detects non-Tauri runtime in node', () => {
    expect(ipc.isTauriRuntime()).toBe(false);
  });

  it('rejects un-stubbed write/read commands with a readable localized error', async () => {
    await expect(ipc.apiCreatePlaylist({ name: 'test' })).rejects.toMatchObject({
      code: 'PREVIEW_MODE',
      message: expect.stringContaining('预览模式'),
    });
    await expect(
      ipc.apiUpdatePlaylist({ id: 'p1', expectedRevision: 1, name: 'x' })
    ).rejects.toMatchObject({ code: 'PREVIEW_MODE' });
    await expect(ipc.apiDeletePlaylist({ id: 'p1', expectedRevision: 1 })).rejects.toMatchObject({
      code: 'PREVIEW_MODE',
    });
    await expect(
      ipc.apiAddPlaylistTracks({ id: 'p1', expectedRevision: 1, trackIds: ['t1'] })
    ).rejects.toMatchObject({ code: 'PREVIEW_MODE' });
    await expect(ipc.apiGetArtist({ id: 'a1' })).rejects.toMatchObject({ code: 'PREVIEW_MODE' });
    await expect(ipc.apiGetAlbum({ id: 'b1' })).rejects.toMatchObject({ code: 'PREVIEW_MODE' });
  });

  it('keeps preview stubs for stubbed read commands', async () => {
    await expect(ipc.apiListPlaylists()).resolves.toEqual({ playlists: [] });
    await expect(ipc.apiListFavorites()).resolves.toMatchObject({
      playlist: { kind: 'favorite', tracks: [] },
    });
  });
});
