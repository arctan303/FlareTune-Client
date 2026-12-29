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

/**
 * FlareTune unified 3-dot interlude indicator (`interludes[]`).
 * Aligned with Web/Android: progressive full-circle luminance fill (0.08 -> 1.0),
 * border glow (0.30 -> 0.96), soft white halo (0 -> 10px), 4s gentle breathing,
 * and optional click-to-seek for 1/3, 2/3, and end of interlude.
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
    size === 'lg' ? 'h-4 w-4' : size === 'sm' ? 'h-2 w-2' : 'h-3 w-3';
  const gapClass =
    size === 'lg' ? 'gap-[22px]' : size === 'sm' ? 'gap-2' : 'gap-3.5';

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
      className={`ft-interlude-dots inline-flex items-center select-none py-1.5 ${gapClass} ${className}`}
      aria-label="间奏中"
      role="status"
    >
      {[0, 1, 2].map((idx) => {
        const start = idx / 3;
        const local = Math.max(0, Math.min(1, (clamped - start) * 3));
        const borderAlpha = 0.3 + 0.66 * local;
        const fillOpacity = 0.08 + 0.92 * local;
        const glowBlur = (size === 'sm' ? 6 : 10) * local;
        const glowAlpha = 0.32 * local;

        const dotEl = (
          <span
            className={`relative flex items-center justify-center rounded-full transition-transform duration-150 ${dotSizeClass} ${
              canSeek ? 'group-hover/dot:scale-110' : ''
            }`}
            style={{
              border: `1.25px solid rgba(255, 255, 255, ${borderAlpha.toFixed(3)})`,
              boxShadow:
                glowAlpha > 0.005
                  ? `0 0 ${glowBlur.toFixed(2)}px rgba(255, 255, 255, ${glowAlpha.toFixed(3)})`
                  : 'none',
            }}
          >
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
            className="group/dot relative inline-flex cursor-pointer items-center justify-center rounded-full p-1 -m-1 focus:outline-none focus-visible:ring-2 focus-visible:ring-white/60"
          >
            {dotEl}
          </button>
        );
      })}
    </div>
  );
}
