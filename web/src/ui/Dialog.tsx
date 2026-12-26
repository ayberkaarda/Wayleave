import { type ReactNode, useEffect, useRef } from 'react';
import './Dialog.css';

interface Props {
  /** The ID of the heading inside. */
  titleId: string;
  /** While locked, neither Escape nor a click outside closes the dialog. */
  locked?: boolean;
  onDismiss: () => void;
  children: ReactNode;
}

/** A modal dialog of the browser, which keeps the focus inside and the page behind it inert. */
export function Dialog({ titleId, locked = false, onDismiss, children }: Props) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const opener = document.activeElement;
    ref.current?.showModal();
    return () => {
      // What opened the dialog may be gone, for example the row that was deleted.
      const target = opener?.isConnected ? opener : document.getElementById('main');
      if (target instanceof HTMLElement) target.focus({ preventScroll: true });
    };
  }, []);

  return (
    <dialog
      ref={ref}
      className="dialog"
      aria-labelledby={titleId}
      onKeyDown={(event) => {
        // Browsers let a second Escape through even if the cancel event is refused.
        if (locked && event.key === 'Escape') event.preventDefault();
      }}
      onCancel={(event) => {
        if (event.target !== ref.current) return;
        event.preventDefault();
        if (!locked) onDismiss();
      }}
      onClose={() => {
        // Something else closed it, for example the back gesture of a phone.
        if (locked) ref.current?.showModal();
        else onDismiss();
      }}
      onPointerDown={(event) => {
        if (!locked && event.target === ref.current) onDismiss();
      }}
    >
      <div className="dialog-panel">{children}</div>
    </dialog>
  );
}
