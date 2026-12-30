import { subscribeLanguage, useT, type MessageKey } from '../../i18n';
import { CONTEXT_MENU_ARIA_LABEL } from '../../i18n/keys';
import React, { useEffect, useState } from 'react';
import { usePresence } from '../../hooks/usePresence';
import { CascadeMenu, type CascadeMenuItem } from './CascadeMenu';

export interface OpenContextMenuOptions {
  ariaLabelKey?: MessageKey;
  ariaLabelParams?: Record<string, string | number>;
  menuWidthClassName?: string;
}

interface ContextMenuState {
  open: boolean;
  x: number;
  y: number;
  items: CascadeMenuItem[];
  ariaLabelKey: MessageKey;
  ariaLabelParams?: Record<string, string | number>;
  menuWidthClassName?: string;
  version: number;
}

const INITIAL_STATE: ContextMenuState = {
  open: false,
  x: 0,
  y: 0,
  items: [],
  ariaLabelKey: CONTEXT_MENU_ARIA_LABEL,
  version: 0,
};

let currentState: ContextMenuState = INITIAL_STATE;
const listeners = new Set<(state: ContextMenuState) => void>();

function notify() {
  for (const listener of listeners) {
    listener(currentState);
  }
}

function sanitizeItems(items: CascadeMenuItem[]): CascadeMenuItem[] {
  const filtered = items.filter(Boolean);
  while (filtered.length > 0 && filtered[0].type === 'divider') {
    filtered.shift();
  }
  while (filtered.length > 0 && filtered[filtered.length - 1].type === 'divider') {
    filtered.pop();
  }
  return filtered;
}

/**
 * Open the global glass context menu at arbitrary viewport coordinates `(x, y)`.
 */
export function openContextMenu(
  x: number,
  y: number,
  items: CascadeMenuItem[],
  opts?: OpenContextMenuOptions
): void {
  const clean = sanitizeItems(items);
  if (clean.length === 0) {
    closeContextMenu();
    return;
  }
  currentState = {
    open: true,
    x,
    y,
    items: clean,
    ariaLabelKey: opts?.ariaLabelKey ?? CONTEXT_MENU_ARIA_LABEL,
    ariaLabelParams: opts?.ariaLabelParams,
    menuWidthClassName: opts?.menuWidthClassName,
    version: currentState.version + 1,
  };
  notify();
}

/**
 * Close the global context menu if currently open.
 */
export function closeContextMenu(): void {
  if (!currentState.open) return;
  currentState = {
    ...currentState,
    open: false,
  };
  notify();
}

/**
 * Global context menu host mounted once at the root of `App.tsx`.
 */
export const ContextMenuHost: React.FC = () => {
  const translate = useT();
  const [state, setState] = useState<ContextMenuState>(currentState);

  useEffect(() => {
    listeners.add(setState);
    return () => {
      listeners.delete(setState);
    };
  }, []);

  // Dismiss any open menu on language change so its labels never stay stale.
  useEffect(() => subscribeLanguage(() => closeContextMenu()), []);

  // Close menu if window loses focus or user right-clicks a blank area without a custom menu
  useEffect(() => {
    if (!state.open) return;
    const onBlur = () => closeContextMenu();
    const onContextMenu = (e: MouseEvent) => {
      if (!e.defaultPrevented) {
        closeContextMenu();
      }
    };
    window.addEventListener('blur', onBlur);
    window.addEventListener('contextmenu', onContextMenu);
    return () => {
      window.removeEventListener('blur', onBlur);
      window.removeEventListener('contextmenu', onContextMenu);
    };
  }, [state.open]);

  const { mounted } = usePresence(state.open, 135);

  if (!mounted || state.items.length === 0) return null;

  return (
    <CascadeMenu
      key={state.version}
      open={state.open}
      anchorPoint={{ x: state.x, y: state.y }}
      items={state.items}
      ariaLabel={translate(state.ariaLabelKey, state.ariaLabelParams)}
      menuWidthClassName={state.menuWidthClassName}
      onOpenChange={(next) => {
        if (!next) closeContextMenu();
      }}
    />
  );
};

export default ContextMenuHost;
