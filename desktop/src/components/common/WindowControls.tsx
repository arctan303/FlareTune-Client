import { useT } from '../../i18n';
import { windowClose, windowMinimize, windowToggleMaximize } from '../../lib/ipc';
import { useWindowMaximized } from '../../hooks/useWindowMaximized';

interface WindowControlsProps {
  /** 'default' follows theme surface tokens; 'stage' uses crisp light glyphs over the dark player stage. */
  variant?: 'default' | 'stage';
  className?: string;
}

export function WindowControls({ variant = 'default', className = '' }: WindowControlsProps) {
  const translate = useT();
  const [maximized, setMaximized] = useWindowMaximized();

  const handleToggleMaximize = async () => {
    const next = await windowToggleMaximize();
    setMaximized(next);
  };

  const baseButtonClass =
    variant === 'stage'
      ? 'text-white/80 hover:bg-white/[0.1] hover:text-white'
      : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary';

  return (
    <div
      className={`flex shrink-0 items-center gap-0.5 pr-2 ${className}`}
      role="group"
    >
      <button
        type="button"
        onClick={() => void windowMinimize()}
        aria-label={translate('最小化')}
        title={translate('最小化')}
        className={`flex h-8 w-11 items-center justify-center rounded-lg transition-colors duration-150 ${baseButtonClass}`}
      >
        <svg
          width="10"
          height="10"
          viewBox="0 0 10 10"
          fill="none"
          aria-hidden="true"
        >
          <line
            x1="0.5"
            y1="5"
            x2="9.5"
            y2="5"
            stroke="currentColor"
            strokeWidth="1"
            shapeRendering="crispEdges"
          />
        </svg>
      </button>

      <button
        type="button"
        onClick={() => void handleToggleMaximize()}
        aria-label={maximized ? translate('还原窗口') : translate('最大化')}
        title={maximized ? translate('还原窗口') : translate('最大化')}
        className={`flex h-8 w-11 items-center justify-center rounded-lg transition-colors duration-150 ${baseButtonClass}`}
      >
        {maximized ? (
          <svg
            width="10"
            height="10"
            viewBox="0 0 10 10"
            fill="none"
            aria-hidden="true"
          >
            <path
              d="M2.5 2.5V0.5H9.5V7.5H7.5"
              stroke="currentColor"
              strokeWidth="1"
              shapeRendering="crispEdges"
            />
            <rect
              x="0.5"
              y="2.5"
              width="7"
              height="7"
              stroke="currentColor"
              strokeWidth="1"
              shapeRendering="crispEdges"
            />
          </svg>
        ) : (
          <svg
            width="10"
            height="10"
            viewBox="0 0 10 10"
            fill="none"
            aria-hidden="true"
          >
            <rect
              x="0.5"
              y="0.5"
              width="9"
              height="9"
              stroke="currentColor"
              strokeWidth="1"
              shapeRendering="crispEdges"
            />
          </svg>
        )}
      </button>

      <button
        type="button"
        onClick={() => void windowClose()}
        aria-label={translate('关闭窗口')}
        title={translate('关闭窗口')}
        className={`flex h-8 w-11 items-center justify-center rounded-lg transition-colors duration-150 ${
          variant === 'stage'
            ? 'text-white/80 hover:bg-red-500/80 hover:text-white'
            : 'text-ft-secondary hover:bg-ft-danger hover:text-ft-danger-fg'
        }`}
      >
        <svg
          width="10"
          height="10"
          viewBox="0 0 10 10"
          fill="none"
          aria-hidden="true"
        >
          <path
            d="M1 1L9 9M9 1L1 9"
            stroke="currentColor"
            strokeWidth="1"
            strokeLinecap="square"
          />
        </svg>
      </button>
    </div>
  );
}
