export const SEEK_STEP_SECONDS = 5;
export const VOLUME_STEP = 0.1;

const TYPING_SELECTOR =
  'input, textarea, select, [contenteditable="true"], [contenteditable=""], [role="slider"]';

/**
 * Controls and composite widgets that own Space / arrow keys natively
 * (button activation, menu navigation, tab roving, listbox selection).
 */
const INTERACTIVE_SELECTOR = [
  'button',
  'a[href]',
  'summary',
  '[role="button"]',
  '[role="menu"]',
  '[role="menubar"]',
  '[role="menuitem"]',
  '[role="menuitemcheckbox"]',
  '[role="menuitemradio"]',
  '[role="listbox"]',
  '[role="option"]',
  '[role="tablist"]',
  '[role="tab"]',
  '[role="switch"]',
  '[role="checkbox"]',
  '[role="radio"]',
  '[role="radiogroup"]',
  '[role="listitem"]',
  '[role="grid"]',
  '[role="tree"]',
].join(', ');

const INTERACTIVE_KEYS = new Set([
  ' ',
  'space',
  'ArrowLeft',
  'arrowleft',
  'ArrowRight',
  'arrowright',
  'ArrowUp',
  'arrowup',
  'ArrowDown',
  'arrowdown',
]);

export type ShortcutAction =
  | 'toggle-play'
  | 'next'
  | 'prev'
  | 'seek-backward'
  | 'seek-forward'
  | 'volume-up'
  | 'volume-down'
  | 'toggle-stage'
  | 'toggle-favorite'
  | 'open-search'
  | 'toggle-shortcuts-help';

export interface ShortcutKeyEventLike {
  key: string;
  code?: string;
  ctrlKey?: boolean;
  metaKey?: boolean;
  altKey?: boolean;
  shiftKey?: boolean;
  isComposing?: boolean;
  keyCode?: number;
  defaultPrevented?: boolean;
  target?: unknown;
}

interface ShortcutTargetLike {
  isContentEditable?: boolean;
  tagName?: string;
  closest?: (selector: string) => unknown;
}

export function isTypingShortcutTarget(target: unknown): boolean {
  if (!target || typeof target !== 'object') return false;
  const node = target as ShortcutTargetLike;
  if (node.isContentEditable) return true;
  const tag = typeof node.tagName === 'string' ? node.tagName.toUpperCase() : '';
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return true;
  return Boolean(node.closest?.(TYPING_SELECTOR));
}

/** True when the event target belongs to a control that consumes Space / arrow keys itself. */
export function isInteractiveShortcutTarget(target: unknown): boolean {
  if (!target || typeof target !== 'object') return false;
  const node = target as ShortcutTargetLike;
  const tag = typeof node.tagName === 'string' ? node.tagName.toUpperCase() : '';
  if (tag === 'BUTTON' || tag === 'SUMMARY' || tag === 'A') {
    return tag !== 'A' || Boolean(node.closest?.('a[href]'));
  }
  return Boolean(node.closest?.(INTERACTIVE_SELECTOR));
}

export interface ShortcutRoutingContext {
  hasOpenModal?: boolean;
}

/**
 * Pure global shortcut router aligned with Web `useKeyboard.js`.
 * Returns the action to execute, or null when the event should be left alone.
 */
export function routeGlobalShortcut(
  e: ShortcutKeyEventLike,
  ctx: ShortcutRoutingContext = {}
): ShortcutAction | null {
  if (!e || e.defaultPrevented) return null;
  if (e.isComposing || e.keyCode === 229) return null;
  if (ctx.hasOpenModal) return null;

  const isTyping = isTypingShortcutTarget(e.target);
  const key = typeof e.key === 'string' ? e.key.toLowerCase() : '';
  const code = e.code ?? '';
  const mod = Boolean(e.ctrlKey || e.metaKey);
  const plain = !e.ctrlKey && !e.altKey && !e.metaKey && !e.shiftKey;

  if (mod && !e.altKey && key === 'k') return 'open-search';
  if (plain && key === '/') return 'open-search';
  if (!mod && !e.altKey && !isTyping && key === '?') return 'toggle-shortcuts-help';

  if (isTyping) return null;
  if (!plain) return null;
  if (
    isInteractiveShortcutTarget(e.target) &&
    (INTERACTIVE_KEYS.has(code) || INTERACTIVE_KEYS.has(key))
  ) {
    return null;
  }

  if (code === 'Space' || key === ' ') return 'toggle-play';
  if (code === 'ArrowLeft' || key === 'arrowleft') return 'seek-backward';
  if (code === 'ArrowRight' || key === 'arrowright') return 'seek-forward';
  if (code === 'ArrowUp' || key === 'arrowup') return 'volume-up';
  if (code === 'ArrowDown' || key === 'arrowdown') return 'volume-down';
  if (code === 'KeyJ' || key === 'j') return 'next';
  if (code === 'KeyK' || key === 'k') return 'prev';
  if (code === 'KeyL' || key === 'l') return 'toggle-stage';
  if (code === 'KeyF' || key === 'f') return 'toggle-favorite';

  return null;
}

import type { MessageKey } from '../i18n';

export interface ShortcutHelpItem {
  keys: string[];
  labelKey: MessageKey;
}

export const SHORTCUT_HELP_ITEMS: ShortcutHelpItem[] = [
  { keys: ['Space'], labelKey: '播放 / 暂停' },
  { keys: ['J'], labelKey: '下一首' },
  { keys: ['K'], labelKey: '上一首' },
  { keys: ['←', '→'], labelKey: '快退 / 快进 5 秒' },
  { keys: ['↑', '↓'], labelKey: '增大 / 减小音量' },
  { keys: ['L'], labelKey: '切换全屏播放器' },
  { keys: ['F'], labelKey: '收藏 / 取消收藏' },
  { keys: ['/', 'Ctrl+K'], labelKey: '搜索' },
  { keys: ['?'], labelKey: '显示 / 隐藏快捷键' },
  { keys: ['Alt+←', 'Alt+→'], labelKey: '后退 / 前进' },
  { keys: ['Esc'], labelKey: '关闭弹窗' },
];
