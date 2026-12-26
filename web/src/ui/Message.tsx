import type { ReactNode } from 'react';
import './Message.css';

interface Props {
  title: string;
  heading?: 'h1' | 'h2' | 'h3';
  children?: ReactNode;
}

/** Says something in the place of what was asked for. */
export function Message({ title, heading: Heading = 'h2', children }: Props) {
  return (
    <div className="message">
      <Heading>{title}</Heading>
      {children}
    </div>
  );
}
