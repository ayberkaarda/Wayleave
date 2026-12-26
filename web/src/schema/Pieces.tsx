import { Fragment } from 'react';
import type { Piece } from '../model/schema';
import { Rule } from '../ui/Rule';

/** A rule with its changes. What is new or gone is marked by its shape as well, and named for screen readers. */
export function Pieces({ pieces }: { pieces: Piece[] }) {
  return pieces.map(({ text, state }, index) => {
    const before = pieces[index - 1]?.text ?? '';
    const space = index > 0 && !before.endsWith('(') && !text.startsWith(')') ? ' ' : '';
    return (
      <Fragment key={index}>
        {space}
        {state === 'same' ? (
          <Rule text={text} />
        ) : state === 'added' ? (
          <ins>
            <Rule text={text} />
          </ins>
        ) : (
          <del>
            <Rule text={text} />
          </del>
        )}
      </Fragment>
    );
  });
}
