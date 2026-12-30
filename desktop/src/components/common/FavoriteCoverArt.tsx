import { useLocale } from '../../i18n';
import { Star } from 'lucide-react';

export interface FavoriteCoverArtProps {
  iconClassName?: string;
  className?: string;
}

/**
 * Unified "My Favorites" cover tile: white surface with red five-point star
 * (aligned with `docs/web/Design.md §2.2`).
 */
export function FavoriteCoverArt({
  iconClassName = 'h-1/2 w-1/2',
  className = '',
}: FavoriteCoverArtProps) {
  useLocale();
  return (
    <div
      className={`flex h-full w-full items-center justify-center bg-zinc-50 ${className}`}
    >
      <Star className={`${iconClassName} fill-rose-500 text-rose-500`} />
    </div>
  );
}
