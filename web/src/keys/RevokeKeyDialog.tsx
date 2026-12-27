import { useState } from 'react';
import { answer, AnswerLost, Refused } from '../api/client';
import { type Key, useRefresh } from '../api/queries';
import { useConsole } from '../app/console';
import { Dialog } from '../ui/Dialog';
import { Notice } from '../ui/Notice';

export function RevokeKeyDialog({ revoked, onClose }: { revoked: Key; onClose: () => void }) {
  const { api, me, signOut } = useConsole();
  const refresh = useRefresh();
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState('');
  const own = revoked.id === me.keyId;

  const revoke = async () => {
    setBusy(true);
    setProblem('');
    try {
      await answer(api.DELETE('/v1/keys/{id}', { params: { path: { id: revoked.id } } })).catch(
        (error: unknown) => {
          // It does not work any more: somebody else was faster, or the answer to an earlier try was lost.
          if (!(error instanceof Refused && error.status === 404)) throw error;
        },
      );
      if (own) signOut();
      else {
        onClose();
        refresh();
      }
    } catch (error) {
      setProblem(
        error instanceof Refused
          ? `Not revoked. ${error.message}`
          : error instanceof AnswerLost
            ? 'No answer. Nobody knows whether the key still works. Trying again is safe.'
            : 'Something went wrong in the console.',
      );
      refresh();
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog titleId="revoke-title" locked={busy} onDismiss={onClose}>
      <h2 id="revoke-title">Revoke this key?</h2>
      <p>
        Whoever uses it is refused from the next request on. This cannot be undone.
        {own && ' It is the key of this console, so you will be signed out.'}
      </p>
      <div className="dialog-subject">
        <p className="anywhere">
          <b>{revoked.name}</b>, {revoked.role.toLowerCase()}
        </p>
        <p className="mono muted">{revoked.id}</p>
      </div>
      <div className="dialog-note">{problem && <Notice>{problem}</Notice>}</div>
      <div className="dialog-buttons">
        <button type="button" className="button" autoFocus disabled={busy} onClick={onClose}>
          {problem ? 'Close' : 'Cancel'}
        </button>
        <button type="button" className="button primary" disabled={busy} onClick={() => void revoke()}>
          {busy ? 'Revoking' : 'Revoke key'}
        </button>
      </div>
    </Dialog>
  );
}
