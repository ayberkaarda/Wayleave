import { useState } from 'react';
import type { Schemas } from '../api/client';
import { useConsole } from '../app/console';
import { Dialog } from '../ui/Dialog';
import { Notice } from '../ui/Notice';
import { activate, type Activation } from './activate';
import { ChangeList } from './Results';

interface Props {
  preview: Schemas['Preview'];
  source: string;
  onClose: () => void;
  onPreviewAgain: () => Promise<void>;
  onDone: (version: number) => void;
}

/** The last look before every check of the tenant uses another schema. */
export function ActivateDialog({ preview, source, onClose, onPreviewAgain, onDone }: Props) {
  const { api, me } = useConsole();
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<Exclude<Activation, { name: 'done' }> | null>(null);
  const before = preview.version;
  const version = before + 1;
  const { changed, checks } = preview;
  const rest = checks.length - changed;

  const run = async (task: () => Promise<void>) => {
    setBusy(true);
    try {
      await task();
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog titleId="activate-title" locked={busy} onDismiss={onClose}>
      <h2 id="activate-title">Activate version {version}?</h2>
      <p>
        Every check in tenant {me.tenant} will use version {version} at once.{' '}
        {checks.length === 0
          ? 'No sample check was run, so nobody knows what changes.'
          : changed === 0
            ? `None of the ${checks.length} sample results changes.`
            : changed === 1
              ? 'This sample result changes:'
              : `These ${changed} sample results change:`}
      </p>
      {changed > 0 && <ChangeList checks={checks} />}
      <div className="dialog-note">
        {failure ? (
          <Notice>{explain(failure, before, version)}</Notice>
        ) : (
          rest > 0 &&
          changed > 0 && (
            <p className="muted">
              The other {rest} sample {rest === 1 ? 'check stays' : 'checks stay'} the same.
            </p>
          )
        )}
      </div>
      <div className="dialog-buttons">
        <button type="button" className="button" autoFocus disabled={busy} onClick={onClose}>
          {failure ? 'Close' : 'Cancel'}
        </button>
        {failure?.name === 'changed' ? (
          <button
            type="button"
            className="button primary activate"
            disabled={busy}
            onClick={() => void run(onPreviewAgain)}
          >
            {busy ? 'Comparing' : 'Compare again'}
          </button>
        ) : (
          <button
            type="button"
            className="button primary activate"
            disabled={busy}
            onClick={() =>
              void run(async () => {
                const result = await activate(api, source, before);
                if (result.name === 'done') onDone(result.version);
                else setFailure(result);
              })
            }
          >
            {busy
              ? `Activating version ${version}`
              : failure
                ? 'Try to activate again'
                : `Activate version ${version}`}
          </button>
        )}
      </div>
    </Dialog>
  );
}

function explain(failure: Exclude<Activation, { name: 'done' }>, before: number, version: number) {
  switch (failure.name) {
    case 'changed':
      return (
        <>
          <b>Not activated.</b> Somebody put another version in force. {failure.reason} Compare again, because
          this preview is out of date.
        </>
      );
    case 'refused':
      return (
        <>
          <b>Not activated.</b> {failure.reason}
          {before > 0 && ` Version ${before} is still active.`}
        </>
      );
    case 'unknown':
      return (
        <>
          <b>No answer.</b>{' '}
          {failure.inForce === null
            ? `Nobody knows whether version ${version} is active.`
            : `Version ${failure.inForce} was still active a moment later.`}{' '}
          Trying again is safe: it cannot be activated twice.
        </>
      );
  }
}
