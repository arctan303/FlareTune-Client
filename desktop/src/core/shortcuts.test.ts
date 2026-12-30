import { describe, expect, it } from 'vitest';
import {
  isInteractiveShortcutTarget,
  isTypingShortcutTarget,
  routeGlobalShortcut,
} from './shortcuts';

function key(k: string, extra: Record<string, unknown> = {}) {
  return { key: k, ...extra };
}

describe('routeGlobalShortcut', () => {
  it('maps plain playback keys', () => {
    expect(routeGlobalShortcut(key(' ', { code: 'Space' }))).toBe('toggle-play');
    expect(routeGlobalShortcut(key('j'))).toBe('next');
    expect(routeGlobalShortcut(key('k'))).toBe('prev');
    expect(routeGlobalShortcut(key('ArrowLeft'))).toBe('seek-backward');
    expect(routeGlobalShortcut(key('ArrowRight'))).toBe('seek-forward');
    expect(routeGlobalShortcut(key('ArrowUp'))).toBe('volume-up');
    expect(routeGlobalShortcut(key('ArrowDown'))).toBe('volume-down');
    expect(routeGlobalShortcut(key('l'))).toBe('toggle-stage');
    expect(routeGlobalShortcut(key('f'))).toBe('toggle-favorite');
  });

  it('opens search via slash or Ctrl+K, and toggles help via ?', () => {
    expect(routeGlobalShortcut(key('/'))).toBe('open-search');
    expect(routeGlobalShortcut(key('k', { ctrlKey: true }))).toBe('open-search');
    expect(routeGlobalShortcut(key('?'))).toBe('toggle-shortcuts-help');
  });

  it('ignores typing targets and open modals', () => {
    const input = { tagName: 'INPUT' };
    expect(isTypingShortcutTarget(input)).toBe(true);
    expect(routeGlobalShortcut(key(' ', { code: 'Space', target: input }))).toBeNull();
    expect(routeGlobalShortcut(key('k', { ctrlKey: true, target: input }))).toBe('open-search');
    expect(routeGlobalShortcut(key('j'), { hasOpenModal: true })).toBeNull();
  });

  it('leaves Space and arrow keys to focused controls and menus', () => {
    const button = { tagName: 'BUTTON' };
    const menuItem = {
      tagName: 'BUTTON',
      closest: (selector: string) => (selector.includes('menuitem') ? menuItem : null),
    };
    const slider = { tagName: 'DIV', closest: (selector: string) => (selector.includes('slider') ? slider : null) };

    expect(isInteractiveShortcutTarget(button)).toBe(true);
    expect(isInteractiveShortcutTarget(menuItem)).toBe(true);
    expect(routeGlobalShortcut(key(' ', { code: 'Space', target: button }))).toBeNull();
    expect(routeGlobalShortcut(key('ArrowDown', { target: menuItem }))).toBeNull();
    expect(routeGlobalShortcut(key('ArrowUp', { target: slider }))).toBeNull();
    // Plain letter shortcuts still work while a control has focus.
    expect(routeGlobalShortcut(key('j', { target: button }))).toBe('next');
    expect(routeGlobalShortcut(key('f', { target: menuItem }))).toBe('toggle-favorite');
  });

  it('ignores modified and composing events', () => {
    expect(routeGlobalShortcut(key('j', { ctrlKey: true }))).toBeNull();
    expect(routeGlobalShortcut(key('j', { shiftKey: true }))).toBeNull();
    expect(routeGlobalShortcut(key('j', { isComposing: true }))).toBeNull();
    expect(routeGlobalShortcut(key('j', { defaultPrevented: true }))).toBeNull();
  });
});
