interface InterludeDotsProps {
  progress: number; // 0.0..1.0
  size?: 'sm' | 'md' | 'lg';
  playing?: boolean;
  interludeStartSec?: number | null;
  interludeEndSec?: number | null;
  onSeekDot?: (timeSec: number) => void;
  className?: string;
}

const DOT_LABELS = [
  '跳转到间奏第 1 阶段（1/3 进度）',
  '跳转到间奏第 2 阶段（2/3 进度）',
  '跳转到间奏结尾（100% 进度）',
];

function easeOutCubic(x: number): number {
  const t = Math.max(0, Math.min(1, x));
  return 1 - (1 - t) ** 3;
}

/**
 * FlareTune unified 3-dot interlude indicator (`interludes[]`).
 * Strictly aligned with Android (`ClassicPlayerLyrics.kt`):
 * - 14px dot diameter (`lg`), 26px gap, 4s smooth cosine breathing (`scale 1.0 -> 1.05`)
 * - Eased progressive full-circle luminance fill (`0.08 -> 1.0`), border (`0.30 -> 0.96`),
 *   and expanding soft white halo (`0 -> 0.32`)
 * - Clickable 1/3, 2/3, and end-of-interlude jump targets with generous hit area.
 */
export function InterludeDots({
  progress,
  size = 'md',
  playing = true,
  interludeStartSec = null,
  interludeEndSec = null,
  onSeekDot,
  className = '',
}: InterludeDotsProps) {
  const clamped = Math.max(0, Math.min(1, progress));
  const dotSizeClass =
    size === 'lg' ? 'h-3.5 w-3.5' : size === 'sm' ? 'h-2 w-2' : 'h-3 w-3';
  const gapClass =
    size === 'lg' ? 'gap-[26px]' : size === 'sm' ? 'gap-2' : 'gap-4';

  const canSeek =
    typeof onSeekDot === 'function' &&
    interludeStartSec != null &&
    interludeEndSec != null &&
    Number.isFinite(interludeStartSec) &&
    Number.isFinite(interludeEndSec) &&
    interludeEndSec > interludeStartSec;

  const handleDotClick = (idx: number) => {
    if (!canSeek || !onSeekDot || interludeStartSec == null || interludeEndSec == null) return;
    const duration = interludeEndSec - interludeStartSec;
    const target = interludeStartSec + duration * ((idx + 1) / 3);
    onSeekDot(target);
  };

  return (
    <div
      data-playing={playing ? 'true' : 'false'}
      className={`ft-interlude-dots ft-content-fade inline-flex items-center select-none py-1.5 ${gapClass} ${className}`}
      aria-label="间奏中"
      role="status"
    >
      {[0, 1, 2].map((idx) => {
        const start = idx / 3;
        const local = Math.max(0, Math.min(1, (clamped - start) * 3));
        const eased = easeOutCubic(local);
        const borderAlpha = 0.3 + 0.66 * eased;
        const fillOpacity = 0.08 + 0.92 * eased;
        const glowOpacity = Math.min(1, eased);

        const dotEl = (
          <span
            className={`relative flex items-center justify-center rounded-full transition-transform duration-150 ${dotSizeClass} ${
              canSeek ? 'group-hover/dot:scale-110' : ''
            }`}
            style={{
              border: `1.25px solid rgba(255, 255, 255, ${borderAlpha.toFixed(3)})`,
            }}
          >
            {/* Static GPU-composited halo layer (opacity only, zero per-frame box-shadow repaint) */}
            <span
              aria-hidden="true"
              className={`pointer-events-none absolute rounded-full bg-white/40 ${
                size === 'sm' ? '-inset-1 blur-[4px]' : '-inset-1.5 blur-[6px]'
              }`}
              style={{ opacity: glowOpacity }}
            />
            <span
              className="absolute inset-0 rounded-full bg-white"
              style={{ opacity: fillOpacity }}
            />
          </span>
        );

        if (!canSeek) {
          return (
            <span key={idx} className="inline-flex items-center justify-center">
              {dotEl}
            </span>
          );
        }

        return (
          <button
            key={idx}
            type="button"
            aria-label={DOT_LABELS[idx]}
            title={DOT_LABELS[idx]}
            onClick={(e) => {
              e.stopPropagation();
              handleDotClick(idx);
            }}
            className="group/dot relative inline-flex cursor-pointer items-center justify-center rounded-full p-2 -m-2 focus:outline-none focus-visible:ring-2 focus-visible:ring-white/60"
          >
            {dotEl}
          </button>
        );
      })}
    </div>
  );
}
