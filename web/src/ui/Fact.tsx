import { Fragment } from 'react';

/** A relationship. If it is too long for a line, it breaks before `#` and `@` and not inside a name. */
export function Fact({ text }: { text: string }) {
  return text.split(/(?=[#@])/).map((part, index) => (
    <Fragment key={index}>
      {index > 0 && <wbr />}
      {part}
    </Fragment>
  ));
}
