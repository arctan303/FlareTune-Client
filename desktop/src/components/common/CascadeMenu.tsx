import { useLocale, t as translate } from '../../i18n';
import React, { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Check, ChevronDown, ChevronLeft, ChevronRight, MoreVertical } from 'lucide-react';
import { usePresence, useRetainedValue } from '../../hooks/usePresence';

export interface CascadeMenuItem {
  id: string;
  type?: 'item' | 'divider';
  label?: string;
  /** Secondary hint text shown on the right (e.g. current submenu value or metadata) */
  valueLabel?: string;
  icon?: React.ReactNode;
  active?: boolean;
  checked?: boolean;
  danger?: boolean;
  disabled?: boolean;
  /** Non-interactive metadata row (rendered with full readability, no hover action) */
  infoOnly?: boolean;
  /** Show a subtle trailing chevron on clickable navigation leaf items */
  trailingChevron?: boolean;
  /** Keep menu open after selecting (e.g. toggling favorite) */
  keepOpen?: boolean;
  dividerBefore?: boolean;
  /** Nested items rendered as a cascading side submenu on desktop or inline accordion on <640px */
  children?: CascadeMenuItem[];
  onSelect?: () => void;
}

export interface CascadeMenuProps {
  items: CascadeMenuItem[];
  /** Custom trigger element; defaults to a ⋮ icon button */
  trigger?: React.ReactNode;
  ariaLabel?: string;
  triggerLabel?: string;
  className?: string;
  triggerClassName?: string;
  align?: 'left' | 'right';
  menuWidthClassName?: string;
  onOpenChange?: (open: boolean) => void;
  /** Controlled open state (optional) */
  open?: boolean;
  /** Anchor position for context-menu style usage (optional) */
  anchorPoint?: { x: number; y: number } | null;
}

interface Point {
  x: number;
  y: number;
}

interface AimOrigin extends Point {
  ts: number;
}

interface SubmenuPlacement {
  top: number;
  left: number;
  side: 'left' | 'right';
}

const VIEWPORT_PADDING = 10;
const SUBMENU_GAP = 6;
const NARROW_BREAKPOINT = 640;
/** Safe Hover Triangle tolerance window in milliseconds */
const SAFE_TRIANGLE_WINDOW_MS = 220;
/** Vertical padding added to submenu corners for forgiving diagonal aim */
const SAFE_TRIANGLE_CORNER_PAD = 10;

/**
 * Geometric Safe Aim Triangle test (1:1 aligned with Web `pointerAimsAtSubmenu`).
 * Tests whether `pointer` lies inside the triangle formed by `origin` and the
 * top/bottom near corners of the open submenu panel.
 */
export function isPointInSafeTriangle(
  origin: Point,
  pointer: Point,
  submenuRect: Pick<DOMRect, 'left' | 'right' | 'top' | 'bottom'>,
  side: 'left' | 'right'
): boolean {
  const edgeX = side === 'right' ? submenuRect.left : submenuRect.right;
  const distance = edgeX - origin.x;
  if (Math.abs(distance) < 1) return false;
  const progress = (pointer.x - origin.x) / distance;
  if (!Number.isFinite(progress) || progress < 0 || progress > 1) return false;
  const upperY = origin.y + (submenuRect.top - SAFE_TRIANGLE_CORNER_PAD - origin.y) * progress;
  const lowerY = origin.y + (submenuRect.bottom + SAFE_TRIANGLE_CORNER_PAD - origin.y) * progress;
  return pointer.y >= upperY && pointer.y <= lowerY;
}

export const CascadeMenu: React.FC<CascadeMenuProps> = ({
  items,
  trigger,
  ariaLabel,
  triggerLabel = translate("更多操作"),
  className,
  triggerClassName,
  align = 'right',
  menuWidthClassName = 'min-w-[212px] max-w-[268px]',
  onOpenChange,
  open: controlledOpen,
  anchorPoint,
}) => {
  useLocale();
  const resolvedAriaLabel = ariaLabel ?? triggerLabel;
  const [uncontrolledOpen, setUncontrolledOpen] = useState(false);
  const isControlled = controlledOpen !== undefined;
  const open = isControlled ? controlledOpen : uncontrolledOpen;
  const { mounted: menuMounted, exiting: menuExiting } = usePresence(open, 125);

  const setOpen = useCallback(
    (next: boolean) => {
      if (!isControlled) setUncontrolledOpen(next);
      onOpenChange?.(next);
    },
    [isControlled, onOpenChange]
  );

  const triggerRef = useRef<HTMLButtonElement | null>(null);
  const menuRef = useRef<HTMLDivElement | null>(null);
  const submenuRef = useRef<HTMLDivElement | null>(null);
  const activeParentBtnRef = useRef<HTMLButtonElement | null>(null);

  // Safe Hover Triangle tracking refs
  const aimOriginRef = useRef<AimOrigin | null>(null);
  const pendingActionTimerRef = useRef<number | null>(null);

  const [isNarrow, setIsNarrow] = useState(() =>
    typeof window !== 'undefined' ? window.innerWidth < NARROW_BREAKPOINT : false
  );
  const [menuPos, setMenuPos] = useState<{ top: number; left: number } | null>(null);
  const [activeSubmenuId, setActiveSubmenuId] = useState<string | null>(null);
  const [submenuAnchorRect, setSubmenuAnchorRect] = useState<DOMRect | null>(null);
  const [submenuPos, setSubmenuPos] = useState<SubmenuPlacement | null>(null);

  const clearPendingTimer = useCallback(() => {
    if (pendingActionTimerRef.current != null) {
      window.clearTimeout(pendingActionTimerRef.current);
      pendingActionTimerRef.current = null;
    }
  }, []);

  const closeSubmenuNow = useCallback(() => {
    clearPendingTimer();
    aimOriginRef.current = null;
    activeParentBtnRef.current = null;
    setActiveSubmenuId(null);
    setSubmenuAnchorRect(null);
    setSubmenuPos(null);
  }, [clearPendingTimer]);

  const openSubmenuNow = useCallback(
    (id: string, buttonEl: HTMLButtonElement) => {
      clearPendingTimer();
      aimOriginRef.current = null;
      activeParentBtnRef.current = buttonEl;
      setActiveSubmenuId(id);
      setSubmenuAnchorRect(buttonEl.getBoundingClientRect());
    },
    [clearPendingTimer]
  );

  useEffect(() => {
    const onResize = () => setIsNarrow(window.innerWidth < NARROW_BREAKPOINT);
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, []);

  useEffect(() => {
    if (!open) {
      closeSubmenuNow();
    }
  }, [open, closeSubmenuNow]);

  useEffect(() => {
    if (!menuMounted) {
      setMenuPos(null);
    }
  }, [menuMounted]);

  // Reset submenu when anchorPoint moves (e.g. user right-clicks elsewhere)
  useEffect(() => {
    if (open && anchorPoint) {
      closeSubmenuNow();
    }
  }, [open, anchorPoint?.x, anchorPoint?.y, closeSubmenuNow]);

  const narrowSubmenuKey = isNarrow ? activeSubmenuId : null;

  // Compute main menu position within viewport (with overflow flip for both modes)
  useLayoutEffect(() => {
    if (!open || !menuMounted) return;
    const menuEl = menuRef.current;
    if (!menuEl) return;

    const menuWidth = menuEl.offsetWidth;
    const menuHeight = menuEl.offsetHeight;
    const vw = window.innerWidth;
    const vh = window.innerHeight;

    let top = VIEWPORT_PADDING;
    let left = VIEWPORT_PADDING;

    if (anchorPoint) {
      // Context menu coordinate mode: flip horizontally/vertically if overflowing viewport
      left = anchorPoint.x;
      top = anchorPoint.y;
      if (left + menuWidth > vw - VIEWPORT_PADDING) {
        const flippedLeft = anchorPoint.x - menuWidth;
        if (flippedLeft >= VIEWPORT_PADDING) left = flippedLeft;
      }
      if (top + menuHeight > vh - VIEWPORT_PADDING) {
        const flippedTop = anchorPoint.y - menuHeight;
        if (flippedTop >= VIEWPORT_PADDING) top = flippedTop;
      }
    } else if (triggerRef.current) {
      const tr = triggerRef.current.getBoundingClientRect();
      top = tr.bottom + 8;
      left = align === 'right' ? tr.right - menuWidth : tr.left;
      if (top + menuHeight > vh - VIEWPORT_PADDING) {
        const above = tr.top - menuHeight - 8;
        if (above >= VIEWPORT_PADDING) top = above;
      }
    }

    left = Math.max(VIEWPORT_PADDING, Math.min(left, vw - menuWidth - VIEWPORT_PADDING));
    top = Math.max(VIEWPORT_PADDING, Math.min(top, vh - menuHeight - VIEWPORT_PADDING));
    setMenuPos({ top, left });
  }, [open, menuMounted, align, anchorPoint, items.length, narrowSubmenuKey, isNarrow]);

  // Compute desktop side-cascading submenu position
  useLayoutEffect(() => {
    if (!open || isNarrow || !activeSubmenuId || !submenuAnchorRect) {
      setSubmenuPos(null);
      return;
    }
    const subEl = submenuRef.current;
    if (!subEl) return;

    const subWidth = subEl.offsetWidth;
    const subHeight = subEl.offsetHeight;
    const vw = window.innerWidth;
    const vh = window.innerHeight;

    let side: 'left' | 'right' = 'right';
    let left = submenuAnchorRect.right + SUBMENU_GAP;
    if (left + subWidth > vw - VIEWPORT_PADDING) {
      const candidateLeft = submenuAnchorRect.left - subWidth - SUBMENU_GAP;
      if (candidateLeft >= VIEWPORT_PADDING || submenuAnchorRect.left > vw - submenuAnchorRect.right) {
        side = 'left';
        left = candidateLeft;
      }
    }
    left = Math.max(VIEWPORT_PADDING, Math.min(left, vw - subWidth - VIEWPORT_PADDING));

    let top = submenuAnchorRect.top - 7;
    if (top + subHeight > vh - VIEWPORT_PADDING) {
      top = vh - subHeight - VIEWPORT_PADDING;
    }
    top = Math.max(VIEWPORT_PADDING, top);

    setSubmenuPos({ top, left, side });
  }, [open, isNarrow, activeSubmenuId, submenuAnchorRect]);

  // Outside click & Escape handler
  useEffect(() => {
    if (!open) return;
    const onPointerDown = (e: MouseEvent) => {
      const target = e.target as Node;
      if (
        menuRef.current?.contains(target) ||
        submenuRef.current?.contains(target) ||
        triggerRef.current?.contains(target)
      ) {
        return;
      }
      setOpen(false);
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        if (activeSubmenuId) {
          closeSubmenuNow();
        } else {
          setOpen(false);
          triggerRef.current?.focus();
        }
      }
    };
    document.addEventListener('mousedown', onPointerDown);
    document.addEventListener('keydown', onKeyDown, true);
    return () => {
      document.removeEventListener('mousedown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown, true);
    };
  }, [open, activeSubmenuId, setOpen, closeSubmenuNow]);

  // Cleanup timers on unmount
  useEffect(() => () => clearPendingTimer(), [clearPendingTimer]);

  /**
   * Check whether a mouse pointer moving in the main menu is currently protected
   * by the Safe Hover Triangle toward the active submenu.
   * Returns remaining protection ms (> 0) if protected, or 0 if not protected.
   */
  const getSafeTriangleProtectionMs = useCallback(
    (clientX: number, clientY: number): number => {
      if (isNarrow || !activeSubmenuId || !submenuPos || !submenuRef.current || !aimOriginRef.current) {
        return 0;
      }
      const origin = aimOriginRef.current;
      const elapsed = performance.now() - origin.ts;
      if (elapsed > SAFE_TRIANGLE_WINDOW_MS) {
        return 0;
      }
      const subRect = submenuRef.current.getBoundingClientRect();
      if (isPointInSafeTriangle(origin, { x: clientX, y: clientY }, subRect, submenuPos.side)) {
        return Math.max(30, SAFE_TRIANGLE_WINDOW_MS - elapsed);
      }
      return 0;
    },
    [isNarrow, activeSubmenuId, submenuPos]
  );

  const handleHoverSiblingLeaf = useCallback(
    (clientX: number, clientY: number) => {
      if (isNarrow || !activeSubmenuId) return;
      const protectMs = getSafeTriangleProtectionMs(clientX, clientY);
      clearPendingTimer();
      if (protectMs > 0) {
        pendingActionTimerRef.current = window.setTimeout(() => {
          pendingActionTimerRef.current = null;
          closeSubmenuNow();
        }, protectMs);
      } else {
        closeSubmenuNow();
      }
    },
    [isNarrow, activeSubmenuId, getSafeTriangleProtectionMs, clearPendingTimer, closeSubmenuNow]
  );

  const handleHoverSiblingSubmenu = useCallback(
    (itemId: string, buttonEl: HTMLButtonElement, clientX: number, clientY: number) => {
      if (isNarrow) return;
      if (activeSubmenuId === itemId) {
        clearPendingTimer();
        aimOriginRef.current = { x: clientX, y: clientY, ts: performance.now() };
        return;
      }
      const protectMs = getSafeTriangleProtectionMs(clientX, clientY);
      clearPendingTimer();
      if (protectMs > 0) {
        pendingActionTimerRef.current = window.setTimeout(() => {
          pendingActionTimerRef.current = null;
          openSubmenuNow(itemId, buttonEl);
        }, protectMs);
      } else {
        openSubmenuNow(itemId, buttonEl);
      }
    },
    [isNarrow, activeSubmenuId, getSafeTriangleProtectionMs, clearPendingTimer, openSubmenuNow]
  );

  const activeSubmenuItem = activeSubmenuId
    ? items.find((i) => i.id === activeSubmenuId && i.children && i.children.length > 0) ?? null
    : null;

  const submenuOpen = Boolean(!menuExiting && !isNarrow && activeSubmenuItem && activeSubmenuItem.children);
  const { mounted: submenuMounted, exiting: submenuExiting } = usePresence(submenuOpen, 105);
  const retainedSubmenuItem = useRetainedValue(submenuOpen ? activeSubmenuItem : null);
  const retainedSubmenuPos = useRetainedValue(submenuOpen && submenuPos ? submenuPos : null);
  const displaySubmenuItem = submenuOpen ? activeSubmenuItem : retainedSubmenuItem;
  const displaySubmenuPos = submenuOpen ? submenuPos : retainedSubmenuPos;

  const handleItemSelect = (item: CascadeMenuItem) => {
    if (item.disabled || item.infoOnly) return;
    item.onSelect?.();
    if (!item.keepOpen) {
      setOpen(false);
    }
  };

  const renderLeafRow = (item: CascadeMenuItem, indented = false) => {
    if (item.type === 'divider') {
      return <div key={item.id} className="my-1.5 h-px bg-ft-border mx-2" role="separator" />;
    }

    if (item.infoOnly) {
      return (
        <React.Fragment key={item.id}>
          {item.dividerBefore && <div className="my-1.5 h-px bg-ft-border mx-2" role="separator" />}
          <div
            role="menuitem"
            aria-disabled="true"
            className={`w-full flex items-center gap-2.5 text-left text-ft-meta rounded-[13px] px-3 py-1.5 text-ft-secondary cursor-default ${
              indented ? 'pl-7' : ''
            }`}
          >
            {item.icon && <span className="shrink-0 w-4 h-4 flex items-center justify-center opacity-75">{item.icon}</span>}
            <span className="shrink-0">{item.label}</span>
            {item.valueLabel && (
              <span className="ml-auto text-ft-meta text-ft-primary truncate max-w-[130px]" title={item.valueLabel}>
                {item.valueLabel}
              </span>
            )}
          </div>
        </React.Fragment>
      );
    }

    const isChecked = Boolean(item.checked || item.active);
    return (
      <React.Fragment key={item.id}>
        {item.dividerBefore && <div className="my-1.5 h-px bg-ft-border mx-2" role="separator" />}
        <button
          type="button"
          role="menuitem"
          disabled={item.disabled}
          onClick={(e) => {
            e.stopPropagation();
            handleItemSelect(item);
          }}
          className={`w-full flex items-center gap-2.5 text-left text-ft-nav transition-colors duration-150 rounded-[13px] px-3 py-2 ${
            indented ? 'pl-7' : ''
          } ${
            item.disabled
              ? 'opacity-40 cursor-not-allowed text-ft-muted'
              : item.danger
              ? 'text-ft-danger hover:bg-ft-danger-bg'
              : isChecked
              ? 'bg-ft-active text-ft-primary font-medium'
              : 'text-ft-primary hover:bg-ft-hover'
          }`}
        >
          {item.icon && <span className="shrink-0 w-4 h-4 flex items-center justify-center opacity-85">{item.icon}</span>}
          <span className="flex-1 truncate">{item.label}</span>
          {item.valueLabel && (
            <span className="text-ft-meta text-ft-secondary shrink-0 max-w-[96px] truncate" title={item.valueLabel}>
              {item.valueLabel}
            </span>
          )}
          {isChecked && <Check className="w-3.5 h-3.5 shrink-0 text-ft-primary" />}
          {item.trailingChevron && !isChecked && (
            <ChevronRight className="w-3.5 h-3.5 shrink-0 text-ft-secondary" />
          )}
        </button>
      </React.Fragment>
    );
  };

  const handleMenuKeyDown = useCallback((e: React.KeyboardEvent<HTMLDivElement>) => {
    const container = e.currentTarget;
    if (!['ArrowDown', 'ArrowUp', 'Home', 'End', ' '].includes(e.key)) return;
    const focusables = Array.from(
      container.querySelectorAll<HTMLButtonElement>('button[role="menuitem"]:not([disabled])')
    );
    if (focusables.length === 0) return;
    const activeEl = document.activeElement as HTMLButtonElement | null;
    const currentIndex = activeEl ? focusables.indexOf(activeEl) : -1;

    if (e.key === 'ArrowDown') {
      e.preventDefault();
      e.stopPropagation();
      const next = currentIndex < 0 ? 0 : (currentIndex + 1) % focusables.length;
      focusables[next]?.focus();
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      e.stopPropagation();
      const prev =
        currentIndex < 0
          ? focusables.length - 1
          : (currentIndex - 1 + focusables.length) % focusables.length;
      focusables[prev]?.focus();
    } else if (e.key === 'Home') {
      e.preventDefault();
      e.stopPropagation();
      focusables[0]?.focus();
    } else if (e.key === 'End') {
      e.preventDefault();
      e.stopPropagation();
      focusables[focusables.length - 1]?.focus();
    } else if (e.key === ' ' && activeEl && focusables.includes(activeEl)) {
      e.preventDefault();
      activeEl.click();
    }
  }, []);

  useEffect(() => {
    if (!submenuMounted || isNarrow) return;
    const raf = requestAnimationFrame(() => {
      const first = submenuRef.current?.querySelector<HTMLButtonElement>(
        'button[role="menuitem"]:not([disabled])'
      );
      if (first && document.activeElement === activeParentBtnRef.current) {
        first.focus();
      }
    });
    return () => cancelAnimationFrame(raf);
  }, [submenuMounted, isNarrow, displaySubmenuItem?.id]);

  return (
    <>
      {!anchorPoint && (
        <button
          ref={triggerRef}
          type="button"
          aria-label={resolvedAriaLabel}
          title={resolvedAriaLabel}
          aria-haspopup="menu"
          aria-expanded={open}
          onClick={(e) => {
            e.stopPropagation();
            setOpen(!open);
          }}
          className={
            triggerClassName ??
            className ??
            'h-8 w-8 rounded-full flex items-center justify-center text-ft-secondary hover:text-ft-primary hover:bg-ft-hover transition-colors duration-150'
          }
        >
          {trigger ?? <MoreVertical className="w-4 h-4" />}
        </button>
      )}

      {menuMounted &&
        createPortal(
          <>
            <div
              ref={menuRef}
              role="menu"
              tabIndex={-1}
              aria-label={resolvedAriaLabel}
              style={{
                position: 'fixed',
                top: menuPos ? `${menuPos.top}px` : '-9999px',
                left: menuPos ? `${menuPos.left}px` : '-9999px',
                visibility: menuPos ? 'visible' : 'hidden',
              }}
              onKeyDown={handleMenuKeyDown}
              onContextMenu={(e) => e.preventDefault()}
              className={`z-[120] p-[7px] rounded-[20px] backdrop-blur-xl bg-ft-popover border border-ft-border-strong shadow-ft-popover ${menuWidthClassName} select-none ${
                menuExiting
                  ? 'ft-popover-exit pointer-events-none'
                  : menuPos
                    ? 'ft-popover-enter'
                    : ''
              }`}
            >
              <div className="flex flex-col gap-0.5 max-h-[70vh] overflow-y-auto">
                {items.map((item) => {
                  if (item.type === 'divider') {
                    return <div key={item.id} className="my-1.5 h-px bg-ft-border mx-2" role="separator" />;
                  }

                  const hasChildren = Boolean(item.children && item.children.length > 0);
                  if (!hasChildren) {
                    return (
                      <div
                        key={item.id}
                        onPointerMove={(e) => {
                          if (e.pointerType !== 'mouse') return;
                          handleHoverSiblingLeaf(e.clientX, e.clientY);
                        }}
                      >
                        {renderLeafRow(item)}
                      </div>
                    );
                  }

                  const isExpanded = activeSubmenuId === item.id;
                  return (
                    <div key={item.id}>
                      {item.dividerBefore && <div className="my-1.5 h-px bg-ft-border mx-2" role="separator" />}
                      <button
                        type="button"
                        role="menuitem"
                        aria-haspopup="menu"
                        aria-expanded={isExpanded}
                        disabled={item.disabled}
                        onPointerMove={(e) => {
                          if (e.pointerType !== 'mouse' || isNarrow || item.disabled) return;
                          handleHoverSiblingSubmenu(item.id, e.currentTarget, e.clientX, e.clientY);
                        }}
                        onPointerLeave={(e) => {
                          if (e.pointerType !== 'mouse' || isNarrow || !isExpanded) return;
                          // Capture exit vertex for the Safe Hover Triangle
                          aimOriginRef.current = { x: e.clientX, y: e.clientY, ts: performance.now() };
                        }}
                        onKeyDown={(e) => {
                          if (e.key === 'ArrowRight' && !item.disabled) {
                            e.preventDefault();
                            e.stopPropagation();
                            openSubmenuNow(item.id, e.currentTarget);
                          }
                        }}
                        onClick={(e) => {
                          e.stopPropagation();
                          if (item.disabled) return;
                          if (isNarrow) {
                            setActiveSubmenuId(isExpanded ? null : item.id);
                          } else {
                            openSubmenuNow(item.id, e.currentTarget);
                          }
                        }}
                        className={`w-full flex items-center gap-2.5 text-left text-ft-nav transition-colors duration-150 rounded-[13px] px-3 py-2 ${
                          item.disabled
                            ? 'opacity-40 cursor-not-allowed text-ft-muted'
                            : isExpanded
                            ? 'bg-ft-active text-ft-primary font-medium'
                            : 'text-ft-primary hover:bg-ft-hover'
                        }`}
                      >
                        {item.icon && (
                          <span className="shrink-0 w-4 h-4 flex items-center justify-center opacity-85">
                            {item.icon}
                          </span>
                        )}
                        <span className="flex-1 truncate">{item.label}</span>
                        {item.valueLabel && (
                          <span className="text-ft-meta text-ft-secondary shrink-0 max-w-[78px] truncate">
                            {item.valueLabel}
                          </span>
                        )}
                        {isNarrow ? (
                          <ChevronDown
                            className={`w-3.5 h-3.5 shrink-0 text-ft-secondary transition-transform duration-150 ${
                              isExpanded ? 'rotate-180' : ''
                            }`}
                          />
                        ) : isExpanded && submenuPos?.side === 'left' ? (
                          <ChevronLeft className="w-3.5 h-3.5 shrink-0 text-ft-primary" />
                        ) : (
                          <ChevronRight className="w-3.5 h-3.5 shrink-0 text-ft-secondary" />
                        )}
                      </button>

                      {/* Narrow viewport (<640px) inline accordion fallback with smooth grid-rows transition */}
                      {isNarrow && item.children && (
                        <div
                          aria-hidden={!isExpanded}
                          className={`grid transition-[grid-template-rows,opacity] duration-150 ease-[cubic-bezier(0.22,1,0.36,1)] ${
                            isExpanded
                              ? 'mt-0.5 mb-1 grid-rows-[1fr] opacity-100'
                              : 'grid-rows-[0fr] opacity-0 pointer-events-none'
                          }`}
                        >
                          <div className="overflow-hidden">
                            <div className="flex flex-col gap-0.5 pl-1 border-l border-ft-border ml-3">
                              {item.children.map((child) => renderLeafRow(child, false))}
                            </div>
                          </div>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            </div>

            {/* Desktop side-cascading glass submenu with bidirectional enter/exit presence */}
            {submenuMounted && !isNarrow && displaySubmenuItem && displaySubmenuItem.children && (
              <div
                key={displaySubmenuItem.id}
                ref={submenuRef}
                role="menu"
                aria-label={displaySubmenuItem.label}
                style={{
                  position: 'fixed',
                  top: displaySubmenuPos ? `${displaySubmenuPos.top}px` : '-9999px',
                  left: displaySubmenuPos ? `${displaySubmenuPos.left}px` : '-9999px',
                  visibility: displaySubmenuPos ? 'visible' : 'hidden',
                }}
                onContextMenu={(e) => e.preventDefault()}
                onPointerEnter={() => {
                  if (submenuExiting) return;
                  clearPendingTimer();
                  aimOriginRef.current = null;
                }}
                onPointerLeave={(e) => {
                  if (submenuExiting || e.pointerType !== 'mouse') return;
                  const related = e.relatedTarget as Node | null;
                  if (related && menuRef.current?.contains(related)) {
                    return;
                  }
                  clearPendingTimer();
                  pendingActionTimerRef.current = window.setTimeout(() => {
                    pendingActionTimerRef.current = null;
                    closeSubmenuNow();
                  }, SAFE_TRIANGLE_WINDOW_MS);
                }}
                onKeyDown={(e) => {
                  if (e.key === 'ArrowLeft') {
                    e.preventDefault();
                    e.stopPropagation();
                    const parentBtn = activeParentBtnRef.current;
                    closeSubmenuNow();
                    parentBtn?.focus();
                    return;
                  }
                  handleMenuKeyDown(e);
                }}
                className={`z-[125] p-[7px] rounded-[20px] backdrop-blur-xl bg-ft-popover border border-ft-border-strong shadow-ft-popover min-w-[192px] max-w-[264px] select-none ${
                  submenuExiting
                    ? `pointer-events-none ${
                        displaySubmenuPos?.side === 'left'
                          ? 'ft-submenu-exit-left'
                          : 'ft-submenu-exit-right'
                      }`
                    : displaySubmenuPos
                      ? displaySubmenuPos.side === 'left'
                        ? 'ft-submenu-enter-left'
                        : 'ft-submenu-enter-right'
                      : ''
                }`}
              >
                <div className="flex flex-col gap-0.5 max-h-[64vh] overflow-y-auto">
                  {displaySubmenuItem.children.map((child) => renderLeafRow(child, false))}
                </div>
              </div>
            )}
          </>,
          document.body
        )}
    </>
  );
};

export default CascadeMenu;
