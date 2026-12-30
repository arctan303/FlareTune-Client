import { t } from '../i18n';
import { NATIVE_STRING_KEYS, type NativeStringField } from '../i18n/keys';
import { invoke } from '@tauri-apps/api/core';
import { isTauriRuntime } from './ipc';

export interface NativeUiStrings {
  toggle_main: string;
  toggle_mini: string;
  lyrics_show: string;
  lyrics_hide: string;
  lyrics_lock: string;
  lyrics_unlock: string;
  play: string;
  pause: string;
  play_pause: string;
  prev: string;
  next: string;
  quit: string;
}

const FIELDS: Record<NativeStringField, keyof NativeUiStrings> = {
  toggleMain: 'toggle_main',
  toggleMini: 'toggle_mini',
  lyricsShow: 'lyrics_show',
  lyricsHide: 'lyrics_hide',
  lyricsLock: 'lyrics_lock',
  lyricsUnlock: 'lyrics_unlock',
  play: 'play',
  pause: 'pause',
  playPause: 'play_pause',
  prev: 'prev',
  next: 'next',
  quit: 'quit',
};

/** Push the active language's native control labels to the Rust shell. */
export async function pushNativeUiStrings(): Promise<void> {
  if (!isTauriRuntime()) return;
  const strings = {} as NativeUiStrings;
  for (const field of Object.keys(FIELDS) as NativeStringField[]) {
    strings[FIELDS[field]] = t(NATIVE_STRING_KEYS[field]);
  }
  try {
    await invoke<void>('native_set_ui_strings', { strings });
  } catch (err) {
    console.warn('[flaretune] failed pushing native UI strings', err);
  }
}
