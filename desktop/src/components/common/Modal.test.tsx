// @vitest-environment jsdom
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { ConfirmDialog, Modal } from './Modal';

describe('Modal', () => {
  it('closes on Escape, traps Tab inside, and restores focus to the trigger', async () => {
    const user = userEvent.setup();
    function Harness() {
      const [open, setOpen] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setOpen(true)}>
            打开弹窗
          </button>
          <Modal
            open={open}
            onClose={() => setOpen(false)}
            title="测试弹窗"
            footer={
              <>
                <button type="button">取消</button>
                <button type="button">确认</button>
              </>
            }
          >
            <input aria-label="名称" />
          </Modal>
        </>
      );
    }
    render(<Harness />);
    const trigger = screen.getByRole('button', { name: '打开弹窗' });
    await user.click(trigger);
    const dialog = await screen.findByRole('dialog', { name: '测试弹窗' });
    expect(dialog).toBeInTheDocument();

    // Initial focus lands on the first focusable control inside the dialog.
    await waitFor(() => expect(screen.getByLabelText('名称')).toHaveFocus());

    // Tab from the last control wraps back to the first instead of escaping.
    const confirm = screen.getByRole('button', { name: '确认' });
    confirm.focus();
    await user.tab();
    // Wraps to the first focusable control in the dialog (the header close button).
    expect(screen.getByRole('button', { name: '关闭' })).toHaveFocus();

    await user.keyboard('{Escape}');
    await waitFor(() => expect(trigger).toHaveFocus());
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('does not close on Escape while busy', async () => {
    const onClose = vi.fn();
    render(
      <Modal open onClose={onClose} title="处理中" busy>
        <p>内容</p>
      </Modal>
    );
    const dialog = await screen.findByRole('dialog');
    expect(dialog).toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe('ConfirmDialog', () => {
  it('invokes confirm handler and renders danger styling', async () => {
    const onConfirm = vi.fn();
    render(
      <ConfirmDialog
        open
        onClose={() => {}}
        onConfirm={onConfirm}
        title="删除歌单"
        description="无法撤销"
        confirmLabel="删除"
        danger
      />
    );
    const button = await screen.findByRole('button', { name: '删除' });
    expect(button.className).toContain('bg-ft-danger');
    await userEvent.click(button);
    expect(onConfirm).toHaveBeenCalledTimes(1);
  });
});
