import { useLocale } from '../../i18n';
import { Repeat, Repeat1, Shuffle } from 'lucide-react';
import type { PlayMode } from '../../core/playbackModes';

interface PlayModeIconProps {
  mode: PlayMode;
  className?: string;
  style?: React.CSSProperties;
}

/**
 * 顺序播放图标：上下两条向右的箭头，与 Android 端 `ClientIcons.Sequence` 保持一致。
 * 单个箭头看起来像“下一首”，不适合作为播放模式的固定标识。
 */
function SequenceIcon({ className, style }: { className?: string; style?: React.CSSProperties }) {
  useLocale();
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      style={style}
      aria-hidden="true"
    >
      <path d="M4 8h15" />
      <path d="M16 4.5 19.5 8 16 11.5" />
      <path d="M4 16h15" />
      <path d="M16 12.5 19.5 16 16 19.5" />
    </svg>
  );
}

/** One icon per playback mode, shared by the player bar and both stages. */
export function PlayModeIcon({ mode, className, style }: PlayModeIconProps) {
  useLocale();
  if (mode === 'single') return <Repeat1 className={className} style={style} />;
  if (mode === 'loop') return <Repeat className={className} style={style} />;
  if (mode === 'random') return <Shuffle className={className} style={style} />;
  return <SequenceIcon className={className} style={style} />;
}
