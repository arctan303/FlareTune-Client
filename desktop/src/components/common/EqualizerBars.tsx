import { useLocale } from '../../i18n';
import React from 'react';

interface EqualizerBarsProps {
  playing: boolean;
  className?: string;
  barHeightClassName?: string;
}

/**
 * True 3-bar audio equalizer using staggered GPU scaleY keyframes.
 * Smoothly settles to resting heights when paused.
 */
export const EqualizerBars: React.FC<EqualizerBarsProps> = ({
  playing,
  className = '',
  barHeightClassName = 'h-3.5',
}) => {
  useLocale();
  return (
    <div className={`flex items-end gap-[2px] ${barHeightClassName} ${className}`} aria-hidden="true">
      <span
        className={`ft-eq-bar h-full w-[2px] rounded-full bg-white ${
          playing ? 'ft-eq-bar-1' : ''
        }`}
        style={playing ? undefined : { transform: 'scaleY(0.36)' }}
      />
      <span
        className={`ft-eq-bar h-full w-[2px] rounded-full bg-white ${
          playing ? 'ft-eq-bar-2' : ''
        }`}
        style={playing ? undefined : { transform: 'scaleY(0.62)' }}
      />
      <span
        className={`ft-eq-bar h-full w-[2px] rounded-full bg-white ${
          playing ? 'ft-eq-bar-3' : ''
        }`}
        style={playing ? undefined : { transform: 'scaleY(0.42)' }}
      />
    </div>
  );
};

export default EqualizerBars;
