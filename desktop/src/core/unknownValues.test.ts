import { describe, expect, it } from 'vitest';
import { isUnknownAlbumName, isUnknownArtistName } from './unknownValues';

describe('unknown metadata sentinels', () => {
  it('treats empty and legacy Chinese placeholders as unknown artists', () => {
    expect(isUnknownArtistName(null)).toBe(true);
    expect(isUnknownArtistName('  ')).toBe(true);
    expect(isUnknownArtistName('未知歌手')).toBe(true);
    expect(isUnknownArtistName('未知艺术家')).toBe(true);
    expect(isUnknownArtistName(' 未知歌手 ')).toBe(true);
    expect(isUnknownArtistName('周杰伦')).toBe(false);
    expect(isUnknownArtistName('Unknown Artist')).toBe(false);
  });

  it('treats empty and legacy Chinese placeholders as unknown albums', () => {
    expect(isUnknownAlbumName(undefined)).toBe(true);
    expect(isUnknownAlbumName('未知专辑')).toBe(true);
    expect(isUnknownAlbumName('叶惠美')).toBe(false);
  });
});
