import type { ReactNode } from 'react';
import { Mark } from './Mark';
import './Notice.css';

/** Something that went wrong next to what it is about. Announced when it appears. */
export function Notice({ children }: { children: ReactNode }) {
  return (
    <div className="notice" role="alert">
      <Mark kind="none" size={22} />
      <div className="anywhere">{children}</div>
    </div>
  );
}
