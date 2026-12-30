// @vitest-environment jsdom
import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { InfiniteScrollTrigger } from './InfiniteScrollTrigger';

type ObserverCallback = (entries: Array<{ isIntersecting: boolean }>) => void;

let observers: Array<{
  cb: ObserverCallback;
  trigger: () => void;
  disconnect: ReturnType<typeof vi.fn>;
}> = [];

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

beforeEach(() => {
  observers = [];
  vi.stubGlobal(
    'IntersectionObserver',
    class {
      private entry: {
        cb: ObserverCallback;
        trigger: () => void;
        disconnect: ReturnType<typeof vi.fn>;
      };
      constructor(cb: ObserverCallback) {
        const disconnect = vi.fn();
        this.entry = {
          cb,
          trigger: () => cb([{ isIntersecting: true }]),
          disconnect,
        };
        observers.push(this.entry);
      }
      observe() {}
      unobserve() {}
      disconnect() {
        this.entry.disconnect();
      }
    }
  );
});

afterEach(() => {
  vi.unstubAllGlobals();
});

async function triggerLatestIntersection() {
  const latest = observers[observers.length - 1];
  expect(latest).toBeDefined();
  await act(async () => {
    latest.trigger();
    await Promise.resolve();
  });
}

describe('InfiniteScrollTrigger', () => {
  it('shows a retry button only when onLoadMore returns false', async () => {
    const onLoadMore = vi
      .fn<() => Promise<boolean>>()
      .mockResolvedValueOnce(false)
      .mockResolvedValueOnce(true);
    render(<InfiniteScrollTrigger hasMore loadingMore={false} onLoadMore={onLoadMore} />);

    await triggerLatestIntersection();
    expect(onLoadMore).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('button', { name: /加载失败，点击重试/ })).toBeInTheDocument();

    await act(async () => {
      fireEvent.click(screen.getByRole('button', { name: /加载失败，点击重试/ }));
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(onLoadMore).toHaveBeenCalledTimes(2);
    expect(screen.queryByRole('button', { name: /加载失败，点击重试/ })).toBeNull();
  });

  it('does not let a stale request finally release a newer request lock', async () => {
    const reqA = deferred<boolean>();
    const reqB = deferred<boolean>();
    const onLoadMore = vi
      .fn<() => Promise<boolean>>()
      .mockImplementationOnce(() => reqA.promise)
      .mockImplementationOnce(() => reqB.promise);

    const { rerender } = render(
      <InfiniteScrollTrigger
        hasMore
        loadingMore={false}
        resetKey="filter-a"
        onLoadMore={onLoadMore}
      />
    );

    await triggerLatestIntersection();
    expect(onLoadMore).toHaveBeenCalledTimes(1);

    // Filter changes mid-flight: lock resets so the new filter can load page 2 (request B).
    rerender(
      <InfiniteScrollTrigger
        hasMore
        loadingMore={false}
        resetKey="filter-b"
        onLoadMore={onLoadMore}
      />
    );
    await triggerLatestIntersection();
    expect(onLoadMore).toHaveBeenCalledTimes(2);

    // Old request A resolves while B is still in flight: must NOT release B's lock.
    await act(async () => {
      reqA.resolve(true);
      await reqA.promise;
      await Promise.resolve();
    });
    expect(screen.queryByRole('button', { name: /加载失败/ })).toBeNull();

    await triggerLatestIntersection();
    expect(onLoadMore).toHaveBeenCalledTimes(2);

    // Resolving B releases the lock so future loads work again.
    await act(async () => {
      reqB.resolve(true);
      await reqB.promise;
      await Promise.resolve();
    });
    await triggerLatestIntersection();
    expect(onLoadMore).toHaveBeenCalledTimes(3);
  });

  it('ignores stale failures after resetKey changes instead of showing failure UI', async () => {
    const reqA = deferred<boolean>();
    const onLoadMore = vi.fn<() => Promise<boolean>>().mockImplementationOnce(() => reqA.promise);
    const { rerender } = render(
      <InfiniteScrollTrigger hasMore loadingMore={false} resetKey="k1" onLoadMore={onLoadMore} />
    );

    await triggerLatestIntersection();
    rerender(
      <InfiniteScrollTrigger hasMore loadingMore={false} resetKey="k2" onLoadMore={onLoadMore} />
    );

    await act(async () => {
      reqA.reject(new Error('stale failure'));
      try {
        await reqA.promise;
      } catch {
        // expected
      }
      await Promise.resolve();
    });

    expect(screen.queryByRole('button', { name: /加载失败/ })).toBeNull();
  });
});
