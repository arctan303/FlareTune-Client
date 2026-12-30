import { useLocale } from '../../i18n';
import { useEffect, useState, type ReactNode } from 'react';
import { Music } from 'lucide-react';

export interface CoverImageProps {
  src?: string | null;
  alt: string;
  className?: string;
  iconClassName?: string;
  fallback?: ReactNode;
  loading?: 'lazy' | 'eager';
  draggable?: boolean;
}

/**
 * Image with a graceful placeholder: renders a neutral music icon both when `src` is
 * missing and when the network image fails to load, instead of a broken-image glyph.
 */
export function CoverImage({
  src,
  alt,
  className,
  iconClassName = 'h-4 w-4',
  fallback,
  loading = 'lazy',
  draggable = false,
}: CoverImageProps) {
  useLocale();
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    setFailed(false);
  }, [src]);

  if (!src || failed) {
    return (
      <div className="flex h-full w-full items-center justify-center text-ft-muted">
        {fallback ?? <Music className={iconClassName} aria-hidden="true" />}
      </div>
    );
  }

  return (
    <img
      src={src}
      alt={alt}
      loading={loading}
      draggable={draggable}
      onError={() => setFailed(true)}
      className={className}
    />
  );
}
