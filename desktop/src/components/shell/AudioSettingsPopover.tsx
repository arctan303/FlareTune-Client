import { useEffect, useRef } from 'react';
import { usePresence } from '../../hooks/usePresence';
import { getQualityLabel } from '../../lib/media';
import { usePlayerStore } from '../../stores/playerStore';
import type { AudioQuality } from '../../types/ipc';
import { SlidingTabs } from '../common/SlidingTabs';

interface AudioSettingsPopoverProps {
  open: boolean;
  onClose: () => void;
  align?: 'top' | 'bottom';
}

const QUALITY_TAB_ITEMS: Array<{ id: AudioQuality; label: string }> = [
  { id: 'standard', label: getQualityLabel('standard') },
  { id: 'high', label: getQualityLabel('high') },
  { id: 'lossless', label: getQualityLabel('lossless') },
];

export function AudioSettingsPopover({
  open,
  onClose,
  align = 'top',
}: AudioSettingsPopoverProps) {
  const ref = useRef<HTMLDivElement>(null);
  const quality = usePlayerStore((s) => s.quality);
  const crossfadeMs = usePlayerStore((s) => s.crossfadeMs);
  const replayGainEnabled = usePlayerStore((s) => s.replayGainEnabled);
  const appliedGainDb = usePlayerStore((s) => s.appliedGainDb);
  const lyricsWindowVisible = usePlayerStore((s) => s.lyricsWindowVisible);
  const lyricsClickThrough = usePlayerStore((s) => s.lyricsClickThrough);

  const setQuality = usePlayerStore((s) => s.setQuality);
  const setCrossfade = usePlayerStore((s) => s.setCrossfade);
  const setReplayGain = usePlayerStore((s) => s.setReplayGain);
  const toggleLyricsWindow = usePlayerStore((s) => s.toggleLyricsWindow);
  const setLyricsClickThrough = usePlayerStore((s) => s.setLyricsClickThrough);

  useEffect(() => {
    if (!open) return;
    const handleOutside = (e: MouseEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) {
        onClose();
      }
    };
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('mousedown', handleOutside);
    window.addEventListener('keydown', handleKey);
    return () => {
      window.removeEventListener('mousedown', handleOutside);
      window.removeEventListener('keydown', handleKey);
    };
  }, [open, onClose]);

  const { mounted, exiting } = usePresence(open, 130);

  if (!mounted) return null;

  return (
    <div
      ref={ref}
      className={`absolute right-0 z-50 w-72 rounded-2xl border border-ft-border-strong bg-ft-popover p-4 shadow-ft-popover backdrop-blur-xl ${
        align === 'top' ? 'bottom-full mb-3 origin-bottom-right' : 'top-full mt-2 origin-top-right'
      } ${exiting ? 'ft-popover-exit pointer-events-none' : 'ft-popover-enter'}`}
    >
      {/* Quality selector */}
      <div className="mb-4">
        <div className="mb-2 flex items-center justify-between text-ft-meta text-ft-secondary">
          <span>流媒体音质</span>
          <span className="font-medium text-ft-primary">{getQualityLabel(quality)}</span>
        </div>
        <SlidingTabs
          items={QUALITY_TAB_ITEMS}
          value={quality}
          onChange={(q) => void setQuality(q)}
          ariaLabel="流媒体音质"
          className="grid grid-cols-3 gap-1 rounded-lg bg-ft-elevated p-1"
          indicatorClassName="rounded-md bg-ft-accent"
          tabClassName="rounded-md py-1.5 text-ft-meta font-medium"
          activeTabClassName="text-ft-accent-fg"
          inactiveTabClassName="text-ft-secondary hover:text-ft-primary"
        />
      </div>

      {/* Crossfade slider */}
      <div className="mb-4">
        <div className="mb-1.5 flex items-center justify-between text-ft-meta">
          <span className="text-ft-secondary">淡入淡出 (Crossfade)</span>
          <span className="tabular-nums font-medium text-ft-primary">
            {crossfadeMs === 0 ? '关闭' : `${(crossfadeMs / 1000).toFixed(1)}s`}
          </span>
        </div>
        <input
          type="range"
          min={0}
          max={12000}
          step={500}
          value={crossfadeMs}
          onChange={(e) => void setCrossfade(Number(e.target.value))}
          aria-label="淡入淡出时长"
          className="ft-slider w-full"
        />
      </div>

      {/* ReplayGain switch */}
      <div className="mb-3 flex items-center justify-between">
        <div>
          <div className="text-ft-nav text-ft-primary">ReplayGain 响度均衡</div>
          {replayGainEnabled && (
            <div className="tabular-nums text-ft-meta text-ft-muted">
              当前增益 {appliedGainDb >= 0 ? `+${appliedGainDb.toFixed(1)}` : appliedGainDb.toFixed(1)} dB
            </div>
          )}
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={replayGainEnabled}
          aria-label="ReplayGain 响度均衡"
          onClick={() => void setReplayGain(!replayGainEnabled)}
          className={`relative h-5 w-9 rounded-full transition-colors duration-160 ${
            replayGainEnabled ? 'bg-ft-accent' : 'bg-ft-track'
          }`}
        >
          <span
            className={`absolute top-0.5 h-4 w-4 rounded-full transition-transform duration-160 ${
              replayGainEnabled
                ? 'translate-x-4 bg-ft-accent-fg'
                : 'translate-x-0.5 bg-ft-surface'
            }`}
          />
        </button>
      </div>

      <div className="my-3 border-t border-ft-border" />

      {/* Desktop lyrics controls */}
      <div className="space-y-2.5">
        <div className="flex items-center justify-between">
          <span className="text-ft-nav text-ft-primary">桌面悬浮歌词</span>
          <button
            type="button"
            role="switch"
            aria-checked={lyricsWindowVisible}
            aria-label="桌面悬浮歌词"
            onClick={() => void toggleLyricsWindow()}
            className={`relative h-5 w-9 rounded-full transition-colors duration-160 ${
              lyricsWindowVisible ? 'bg-ft-accent' : 'bg-ft-track'
            }`}
          >
            <span
              className={`absolute top-0.5 h-4 w-4 rounded-full transition-transform duration-160 ${
                lyricsWindowVisible
                  ? 'translate-x-4 bg-ft-accent-fg'
                  : 'translate-x-0.5 bg-ft-surface'
              }`}
            />
          </button>
        </div>

        <div
          className={`grid transition-[grid-template-rows,opacity] duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
            lyricsWindowVisible ? 'grid-rows-[1fr] opacity-100' : 'grid-rows-[0fr] opacity-0'
          }`}
        >
          <div className="overflow-hidden">
            <div className="flex items-center justify-between pt-0.5">
              <span className="text-ft-nav text-ft-secondary">歌词鼠标穿透</span>
              <button
                type="button"
                role="switch"
                tabIndex={lyricsWindowVisible ? 0 : -1}
                aria-checked={lyricsClickThrough}
                aria-label="歌词鼠标穿透"
                onClick={() => void setLyricsClickThrough(!lyricsClickThrough)}
                className={`relative h-5 w-9 rounded-full transition-colors duration-160 ${
                  lyricsClickThrough ? 'bg-ft-accent' : 'bg-ft-track'
                }`}
              >
                <span
                  className={`absolute top-0.5 h-4 w-4 rounded-full transition-transform duration-160 ${
                    lyricsClickThrough
                      ? 'translate-x-4 bg-ft-accent-fg'
                      : 'translate-x-0.5 bg-ft-surface'
                  }`}
                />
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
