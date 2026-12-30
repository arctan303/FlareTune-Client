import { useLocale } from '../../i18n';
import React, { useEffect, useRef, useState } from 'react';

export interface CrossfadeCoverProps {
  src: string | null | undefined;
  alt: string;
  className?: string;
  imgClassName?: string;
  fallback?: React.ReactNode;
}

/**
 * Dual-layer crossfade album cover.
 * Keeps the previous artwork underneath until the new artwork finishes decoding,
 * then smoothly fades the new layer from opacity 0 -> 1 (220ms ease-out) with zero white flash.
 */
export const CrossfadeCover: React.FC<CrossfadeCoverProps> = ({
  src,
  alt,
  className = '',
  imgClassName = 'h-full w-full object-cover',
  fallback,
}) => {
  useLocale();
  const normalizedSrc = src || null;
  const [activeSrc, setActiveSrc] = useState<string | null>(normalizedSrc);
  const [prevSrc, setPrevSrc] = useState<string | null>(null);
  const [incomingLoaded, setIncomingLoaded] = useState(true);
  const clearTimerRef = useRef<number | null>(null);

  useEffect(() => {
    if (normalizedSrc === activeSrc) return;

    if (clearTimerRef.current !== null) {
      window.clearTimeout(clearTimerRef.current);
      clearTimerRef.current = null;
    }

    setPrevSrc(activeSrc);
    setActiveSrc(normalizedSrc);
    setIncomingLoaded(!normalizedSrc);

    if (!normalizedSrc) {
      clearTimerRef.current = window.setTimeout(() => {
        setPrevSrc(null);
        clearTimerRef.current = null;
      }, 240);
    }

    return () => {
      if (clearTimerRef.current !== null) {
        window.clearTimeout(clearTimerRef.current);
        clearTimerRef.current = null;
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [normalizedSrc]);

  const handleLoad = () => {
    setIncomingLoaded(true);
    if (clearTimerRef.current !== null) {
      window.clearTimeout(clearTimerRef.current);
    }
    clearTimerRef.current = window.setTimeout(() => {
      setPrevSrc(null);
      clearTimerRef.current = null;
    }, 240);
  };

  return (
    <div className={`relative h-full w-full overflow-hidden ${className}`}>
      {/* Fallback layer when neither image is available */}
      {!activeSrc && !prevSrc && fallback}

      {/* Previous cover kept underneath during crossfade */}
      {prevSrc && (
        <img
          src={prevSrc}
          alt=""
          aria-hidden="true"
          className={`absolute inset-0 ${imgClassName}`}
        />
      )}

      {/* Active / incoming cover */}
      {activeSrc ? (
        <img
          key={activeSrc}
          src={activeSrc}
          alt={alt}
          onLoad={handleLoad}
          onError={handleLoad}
          className={`absolute inset-0 transition-opacity duration-[220ms] ease-out ${imgClassName} ${
            incomingLoaded ? 'opacity-100' : 'opacity-0'
          }`}
        />
      ) : prevSrc ? (
        <div className="absolute inset-0 transition-opacity duration-[220ms] ease-out opacity-100">
          {fallback}
        </div>
      ) : null}
    </div>
  );
};

export default CrossfadeCover;
