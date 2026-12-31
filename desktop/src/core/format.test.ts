import { describe, expect, it } from 'vitest';
import { formatTrackIdForCopy, formatTrackInfoForCopy } from './format';

describe('copy format contract (aligned with Web)', () => {
  it('formats track info as "标题 - 歌手"', () => {
    expect(
      formatTrackInfoForCopy({
        displayTitle: '晴天',
        title: '晴天 (Live)',
        artist: '周杰伦',
      })
    ).toBe('晴天 - 周杰伦');
  });

  it('falls back when title/artist is missing', () => {
    expect(formatTrackInfoForCopy({ title: '  无题  ', artist: '  ' })).toBe('无题 - 未知歌手');
  });

  it('formats track id with the `id:` prefix', () => {
    expect(formatTrackIdForCopy('local:abc')).toBe('id:local:abc');
  });
});
