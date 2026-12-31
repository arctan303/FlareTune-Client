import { useLocale } from '../../i18n';
export function BrandMark({ className = 'h-4 w-4' }: { className?: string }) {
  useLocale();
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 108 108"
      className={className}
      aria-hidden="true"
      focusable="false"
    >
      <rect
        x="2"
        y="2"
        width="104"
        height="104"
        rx="24"
        fill="#111113"
        stroke="rgba(255, 255, 255, 0.16)"
        strokeWidth="2"
      />
      <g transform="translate(53.5 53.5) scale(1.24)" fill="#FAFAFA">
        <path d="M-1.5,-21.6 Q-1.5,-23.7 0.56,-23.31 L17.45,-20.1 Q19.1,-19.79 19.1,-18.11 V-15.14 Q19.1,-13.58 17.57,-13.87 L7.69,-15.75 Q6.1,-16.05 6.1,-14.43 V10.8 C6.1,12.45 5.9,13.83 5.605,14.87 A12.6,10.2 -14.9 1,1 -2.15,3.45 Q-1.5,3.62 -1.5,3.12 Z" />
      </g>
    </svg>
  );
}
