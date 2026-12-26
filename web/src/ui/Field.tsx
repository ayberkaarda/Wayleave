import type { ReactNode } from 'react';

interface Props {
  /** The ID of the input. It should point to `<id>-hint` with `aria-describedby`. */
  id: string;
  label: string;
  /** Stays outside the label, so it is not read as a part of the name. */
  hint?: ReactNode;
  wrong?: boolean;
  children: ReactNode;
}

export function Field({ id, label, hint, wrong = false, children }: Props) {
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      {children}
      <span id={`${id}-hint`} className={wrong ? 'field-error' : 'field-hint'}>
        {hint}
      </span>
    </div>
  );
}
