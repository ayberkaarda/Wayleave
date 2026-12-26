import { Fact } from '../ui/Fact';
import { Dialog } from '../ui/Dialog';
import { useWrite } from './useWrite';
import { WriteNote } from './WriteNote';

interface Props {
  relationship: string;
  onClose: () => void;
  onDeleted: (revision: number) => void;
}

export function DeleteDialog({ relationship, onClose, onDeleted }: Props) {
  const { state, write } = useWrite(onDeleted);
  const busy = state.name === 'busy';
  return (
    <Dialog titleId="delete-title" locked={busy} onDismiss={onClose}>
      <h2 id="delete-title">Delete this relationship?</h2>
      <p>Every check stops using it at once. What it gives is lost, and what it blocks is open again.</p>
      <p className="dialog-subject mono">
        <Fact text={relationship} />
      </p>
      <WriteNote state={state} what="deleted" calm="You can add it again later." />
      <div className="dialog-buttons">
        <button type="button" className="button" autoFocus disabled={busy} onClick={onClose}>
          {state.name === 'ready' || busy ? 'Cancel' : 'Close'}
        </button>
        {state.name !== 'unknown' && (
          <button
            type="button"
            className="button primary"
            disabled={busy}
            onClick={() => {
              void write({ operation: 'DELETE', relationship });
            }}
          >
            {busy ? 'Deleting' : 'Delete relationship'}
          </button>
        )}
      </div>
    </Dialog>
  );
}
