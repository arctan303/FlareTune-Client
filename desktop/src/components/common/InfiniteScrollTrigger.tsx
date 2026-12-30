import { useT } from '../../i18n';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Loader2, RefreshCw } from 'lucide-react';

export interface InfiniteScrollTriggerProps {
  enabled?: boolean;
  hasMore: boolean;
  loadingMore: boolean;
  onLoadMore: () => Promise<boolean | void> | void;
  /** Reset failure state when filter/query/route changes */
  resetKey?: string;
}

/**
 * Seamless infinite pagination sentinel (aligned with Web InfiniteSongLoader):
 * - Prefetches 720px before reaching the bottom of the nearest scroll ancestor
 * - Concurrency lock prevents duplicate fetches
 * - Stops auto-triggering on error and shows an in-place retry button
 */
export const InfiniteScrollTrigger: React.FC<InfiniteScrollTriggerProps> = ({
  enabled = true,
  hasMore,
  loadingMore,
  onLoadMore,
  resetKey = '',
}) => {
  const translate = useT();
  const sentinelRef = useRef<HTMLDivElement | null>(null);
  const inFlightRef = useRef(false);
  const requestIdRef = useRef(0);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    requestIdRef.current += 1;
    setFailed(false);
    inFlightRef.current = false;
  }, [resetKey]);

  const triggerLoad = useCallback(async () => {
    if (!enabled || !hasMore || loadingMore || inFlightRef.current) return;
    const requestId = ++requestIdRef.current;
    inFlightRef.current = true;
    setFailed(false);
    try {
      const res = await onLoadMore();
      if (res === false && requestIdRef.current === requestId) {
        setFailed(true);
      }
    } catch {
      if (requestIdRef.current === requestId) {
        setFailed(true);
      }
    } finally {
      // Only the latest request may release the lock or clear failure state.
      if (requestIdRef.current === requestId) {
        inFlightRef.current = false;
      }
    }
  }, [enabled, hasMore, loadingMore, onLoadMore]);

  useEffect(() => {
    if (!enabled || !hasMore || loadingMore || failed) return;
    const el = sentinelRef.current;
    if (!el || typeof IntersectionObserver === 'undefined') return;

    // Find nearest scrollable ancestor so rootMargin works inside overflow-y-auto panes
    let scrollRoot: Element | null = el.parentElement;
    while (scrollRoot) {
      const style = window.getComputedStyle(scrollRoot);
      if (style.overflowY === 'auto' || style.overflowY === 'scroll') {
        break;
      }
      scrollRoot = scrollRoot.parentElement;
    }

    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          void triggerLoad();
        }
      },
      {
        root: scrollRoot,
        rootMargin: '0px 0px 720px 0px',
        threshold: 0,
      }
    );

    observer.observe(el);
    return () => observer.disconnect();
  }, [enabled, hasMore, loadingMore, failed, triggerLoad]);

  if (!hasMore) return null;

  return (
    <div ref={sentinelRef} className="flex items-center justify-center py-5">
      {loadingMore ? (
        <div className="flex items-center gap-2 text-ft-meta text-ft-muted">
          <Loader2 className="h-4 w-4 animate-spin" />
          <span>{translate("加载中…")}</span>
        </div>
      ) : failed ? (
        <button
          type="button"
          onClick={() => void triggerLoad()}
          className="flex items-center gap-1.5 rounded-full border border-ft-border-strong bg-ft-surface px-4 py-1.5 text-ft-meta text-ft-primary transition-colors hover:bg-ft-hover"
        >
          <RefreshCw className="h-3.5 w-3.5" />
          <span>{translate("加载失败，点击重试")}</span>
        </button>
      ) : (
        <div className="h-2 w-full" aria-hidden="true" />
      )}
    </div>
  );
};

export default InfiniteScrollTrigger;
