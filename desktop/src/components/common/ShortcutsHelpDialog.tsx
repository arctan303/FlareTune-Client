import { useT } from '../../i18n';
import { Keyboard } from 'lucide-react';
import { SHORTCUT_HELP_ITEMS } from '../../core/shortcuts';
import { Modal } from './Modal';

export interface ShortcutsHelpDialogProps {
  open: boolean;
  onClose: () => void;
}

export function ShortcutsHelpDialog({ open, onClose }: ShortcutsHelpDialogProps) {
  const translate = useT();
  return (
    <Modal
      open={open}
      onClose={onClose}
      title={
        <span className="flex items-center gap-2">
          <Keyboard className="h-4 w-4" aria-hidden="true" />
          <span>{translate("键盘快捷键")}</span>
        </span>
      }
      maxWidthClassName="max-w-md"
    >
      <ul className="divide-y divide-ft-border/60">
        {SHORTCUT_HELP_ITEMS.map((item) => (
          <li
            key={item.labelKey}
            className="flex items-center justify-between gap-4 py-2 text-ft-nav"
          >
            <span className="text-ft-secondary">{translate(item.labelKey)}</span>
            <span className="flex shrink-0 items-center gap-1">
              {item.keys.map((keyLabel) => (
                <kbd
                  key={keyLabel}
                  className="inline-flex min-w-[24px] items-center justify-center rounded-md border border-ft-border-strong bg-ft-elevated px-1.5 py-0.5 font-mono text-ft-meta font-medium tabular-nums text-ft-primary"
                >
                  {keyLabel}
                </kbd>
              ))}
            </span>
          </li>
        ))}
      </ul>
    </Modal>
  );
}
