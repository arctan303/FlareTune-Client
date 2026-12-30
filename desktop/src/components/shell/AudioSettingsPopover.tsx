import { useT, type MessageKey } from '../../i18n';
import { useEffect, useRef } from 'react';
import { usePresence } from '../../hooks/usePresence';
import { getQualityLabel } from '../../lib/media';
import { useLibraryStore } from '../../stores/libraryStore';
import { usePlayerStore } from '../../stores/playerStore';
import type { AudioQuality } from '../../types/ipc';
import { SlidingTabs } from '../common/SlidingTabs';
import { ToggleSwitch } from '../common/ToggleSwitch';

interface AudioSettingsPopoverProps {
  open: boolean;
  onClose: () => void;
  align?: 'top' | 'bottom';
}

const QUALITY_TAB_ITEMS: Array<{ id: AudioQuality; label: MessageKey }> = [
  { id: 'standard', label: getQualityLabel('standard') },
  { id: 'high', label: getQualityLabel('high') },
  { id: 'lossless', label: getQualityLabel('lossless') },
];

export function AudioSettingsPopover({
  open,
  onClose,
  align = 'top',
}: AudioSettingsPopoverProps) {
  const translate = useT();
  const ref = useRef<HTMLDivElement>(null);
  const lastCrossfadeMsRef = useRef(5000);
  const hasExternalSource = useLibraryStore((s) => s.sources.some((src) => src.isExternal));
  const quality = usePlayerStore((s) => s.quality);
  const crossfadeMs = usePlayerStore((s) => s.crossfadeMs);
  const replayGainEnabled = usePlayerStore((s) => s.replayGainEnabled);

  const setQuality = usePlayerStore((s) => s.setQuality);
  const setCrossfade = usePlayerStore((s) => s.setCrossfade);
  const setReplayGain = usePlayerStore((s) => s.setReplayGain);

  const crossfadeEnabled = crossfadeMs > 0;
  if (crossfadeMs > 0) {
    lastCrossfadeMsRef.current = Math.min(12000, Math.max(1000, crossfadeMs));
  }
  const crossfadeSec = Math.max(1, Math.min(12, Math.round(crossfadeMs / 1000)));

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
      className={`absolute right-0 z-50 w-64 space-y-3.5 rounded-2xl border border-ft-border-strong bg-ft-popover p-3.5 shadow-ft-popover backdrop-blur-xl ${
        align === 'top' ? 'bottom-full mb-3 origin-bottom-right' : 'top-full mt-2 origin-top-right'
      } ${exiting ? 'ft-popover-exit pointer-events-none' : 'ft-popover-enter'}`}
    >
      {/* Online quality selector (only when external sources are enabled) */}
      {hasExternalSource && (
        <div>
          <div className="mb-2 text-ft-meta font-medium text-ft-secondary">{translate("在线音质")}</div>
          <SlidingTabs
            items={QUALITY_TAB_ITEMS.map((item) => ({ ...item, label: translate(item.label) }))}
            value={quality}
            onChange={(q) => void setQuality(q)}
            ariaLabel={translate("在线音质")}
            className="grid grid-cols-3 gap-1 rounded-lg bg-ft-elevated p-1"
            indicatorClassName="rounded-md bg-ft-accent"
            tabClassName="rounded-md py-1.5 text-ft-meta font-medium"
            activeTabClassName="text-ft-accent-fg"
            inactiveTabClassName="text-ft-secondary hover:text-ft-primary"
          />
        </div>
      )}

      {/* Crossfade: switch first, expandable 1-12s duration slider when enabled */}
      <div className={hasExternalSource ? 'border-t border-ft-border pt-3.5' : ''}>
        <div className="flex items-center justify-between">
          <span className="text-ft-nav text-ft-primary">{translate("切歌淡入淡出")}</span>
          <ToggleSwitch
            checked={crossfadeEnabled}
            onChange={(next) => void setCrossfade(next ? lastCrossfadeMsRef.current : 0)}
            ariaLabel={translate("切歌淡入淡出")}
            size="sm"
          />
        </div>

        <div
          className={`grid transition-[grid-template-rows,opacity] duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
            crossfadeEnabled ? 'grid-rows-[1fr] opacity-100' : 'grid-rows-[0fr] opacity-0'
          }`}
        >
          <div className="overflow-hidden">
            <div className="flex items-center gap-3 pt-3">
              <input
                type="range"
                min={1000}
                max={12000}
                step={1000}
                value={crossfadeEnabled ? crossfadeSec * 1000 : lastCrossfadeMsRef.current}
                onChange={(e) => void setCrossfade(Number(e.target.value))}
                disabled={!crossfadeEnabled}
                aria-label={translate("淡入淡出时长")}
                className="ft-slider flex-1"
              />
              <span className="w-8 shrink-0 text-right text-ft-meta tabular-nums text-ft-secondary">
                {crossfadeEnabled ? translate("{p0} 秒", { p0: (crossfadeSec) }) : ''}
              </span>
            </div>
          </div>
        </div>
      </div>

      {/* ReplayGain switch */}
      <div className="flex items-center justify-between border-t border-ft-border pt-3.5">
        <span className="text-ft-nav text-ft-primary">{translate("音量均衡")}</span>
        <ToggleSwitch
          checked={replayGainEnabled}
          onChange={(next) => void setReplayGain(next)}
          ariaLabel={translate("音量均衡")}
          size="sm"
        />
      </div>
    </div>
  );
}
