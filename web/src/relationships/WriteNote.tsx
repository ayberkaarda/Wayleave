import { Notice } from '../ui/Notice';
import type { WriteState } from './useWrite';

/** What became of a change. Holds its place, so the buttons below it do not move. */
export function WriteNote({
  state,
  calm,
  what,
}: {
  state: WriteState;
  calm: string;
  what: 'added' | 'deleted';
}) {
  return (
    <div className="dialog-note">
      {state.name === 'refused' ? (
        <Notice>
          <b>Not {what}.</b> {state.reason}
        </Notice>
      ) : state.name === 'unknown' ? (
        <Notice>
          <b>No answer.</b> Nobody knows whether it was {what}. Close this and look at the list before you try
          again.
        </Notice>
      ) : (
        <p className="muted">{calm}</p>
      )}
    </div>
  );
}
