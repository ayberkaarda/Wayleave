import { Fragment } from 'react';

/** The text of a rule that wraps between its parts, but neither inside an arrow nor after a minus. */
export function Rule({ text }: { text: string }) {
  return text
    .replace(/([+&-]) /g, '$1\u00a0')
    .split(' ')
    .map((part, index) => (
      <Fragment key={index}>
        {index > 0 && ' '}
        {part.includes('-') ? <span className="nowrap">{part}</span> : part}
      </Fragment>
    ));
}
