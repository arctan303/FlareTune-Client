import type { MessageKey } from './messages/en';

/**
 * Message keys stored as data sentinels in state / IPC payloads.
 * Stores keep the key (not a translated string) so language switches redraw correctly.
 */
export const DEFAULT_DEVICE_LABEL: MessageKey = '其他设备';
export const FAVORITE_PLAYLIST_NAME: MessageKey = '我的收藏';
export const SOURCES_ERROR_KEY: MessageKey = '加载音源列表失败，请重试';
export const PLAY_STATS_ERROR_KEY: MessageKey = '加载播放统计失败，请重试';
export const GENERIC_ERROR_KEY: MessageKey = '操作失败，请重试';
export const CONTEXT_MENU_ARIA_LABEL: MessageKey = '右键菜单';

export type NativeStringField =
  | 'toggleMain'
  | 'toggleMini'
  | 'lyricsShow'
  | 'lyricsHide'
  | 'lyricsLock'
  | 'lyricsUnlock'
  | 'play'
  | 'pause'
  | 'playPause'
  | 'prev'
  | 'next'
  | 'quit';

/** Message keys pushed to Rust for the tray menu and Windows taskbar thumbnail toolbar. */
export const NATIVE_STRING_KEYS: Record<NativeStringField, MessageKey> = {
  toggleMain: '显示 / 隐藏主窗口',
  toggleMini: '迷你播放器',
  lyricsShow: '显示桌面歌词',
  lyricsHide: '隐藏桌面歌词',
  lyricsLock: '锁定桌面歌词',
  lyricsUnlock: '解锁桌面歌词',
  play: '播放',
  pause: '暂停',
  playPause: '播放 / 暂停',
  prev: '上一首',
  next: '下一首',
  quit: '退出程序',
};
