import { type SyntheticEvent, useState } from 'react';
import { answer, AnswerLost, Refused, type Schemas } from '../api/client';
import { useRefresh } from '../api/queries';
import { useConsole } from '../app/console';
import type { Role } from '../auth/session';
import { Copy } from '../ui/Copy';
import { Dialog } from '../ui/Dialog';
import { Field } from '../ui/Field';
import { Notice } from '../ui/Notice';

const ROLES: [Role, string, string][] = [
  ['READER', 'Reader', 'Checks, and reads relationships and the schema.'],
  ['WRITER', 'Writer', 'Also adds and deletes relationships.'],
  ['ADMIN', 'Admin', 'Also changes the schema and the keys, and reads the audit log.'],
];

/** Name and role, then the secret. The service keeps only a hash of it, so this is the one time it can be seen. */
export function CreateKeyDialog({ onClose }: { onClose: () => void }) {
  const { api, me } = useConsole();
  const refresh = useRefresh();
  const [name, setName] = useState('');
  const [role, setRole] = useState<Role>('READER');
  const [confirming, setConfirming] = useState(false);
  const [missing, setMissing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState('');
  const [created, setCreated] = useState<Schemas['CreatedKey'] | null>(null);
  const chosen = ROLES.find(([value]) => value === role);

  const next = (event: SyntheticEvent) => {
    event.preventDefault();
    setMissing(name.trim() === '');
    if (name.trim() === '') document.getElementById('key-name')?.focus();
    else setConfirming(true);
  };

  const create = async () => {
    setBusy(true);
    setProblem('');
    try {
      setCreated(await answer(api.POST('/v1/keys', { body: { name: name.trim(), role } })));
    } catch (error) {
      setProblem(
        error instanceof Refused
          ? `Not created. ${error.message}`
          : error instanceof AnswerLost
            ? 'No answer. If the key appears in the list, revoke it: nobody has seen its secret.'
            : 'Something went wrong in the console.',
      );
    } finally {
      setBusy(false);
      refresh();
    }
  };

  if (created) {
    return (
      // Closing by accident would lose the secret, so only the button closes this.
      <Dialog key="secret" titleId="secret-title" locked onDismiss={onClose}>
        <h2 id="secret-title">Copy the key now</h2>
        <p>This is the only time that it is shown. The service cannot show it again.</p>
        <div className="dialog-subject">
          <p className="mono secret">{created.secret}</p>
          <Copy text={created.secret} what="the key" />
        </div>
        <p className="muted">
          “{created.name}” is {article(created.role)} key and works from now on.
        </p>
        <div className="dialog-buttons">
          <button type="button" className="button primary" onClick={onClose}>
            I have stored it
          </button>
        </div>
      </Dialog>
    );
  }

  return (
    <Dialog key="form" titleId="create-title" locked={busy} onDismiss={onClose}>
      {confirming ? (
        <>
          <h2 id="create-title">Create this key?</h2>
          <p>It works in tenant {me.tenant} at once, for everybody who has it.</p>
          <div className="dialog-subject">
            <p className="anywhere">
              <b>{name.trim()}</b>, {chosen?.[1].toLowerCase()}
            </p>
            <p className="muted">{chosen?.[2]}</p>
          </div>
          <div className="dialog-note">{problem && <Notice>{problem}</Notice>}</div>
          <div className="dialog-buttons">
            <button
              type="button"
              className="button"
              disabled={busy}
              onClick={() => {
                setProblem('');
                setConfirming(false);
              }}
            >
              Back
            </button>
            <button
              type="button"
              className="button primary"
              autoFocus
              disabled={busy}
              onClick={() => void create()}
            >
              {busy ? 'Creating' : 'Create key'}
            </button>
          </div>
        </>
      ) : (
        <form onSubmit={next} noValidate>
          <h2 id="create-title">Create a key</h2>
          <div className="dialog-fields">
            <Field
              id="key-name"
              label="Name"
              hint={missing ? 'Give it a name.' : 'The audit log shows this name.'}
              wrong={missing}
            >
              <input
                id="key-name"
                className="input"
                value={name}
                maxLength={100}
                placeholder="Who or what uses it"
                autoComplete="off"
                aria-invalid={missing}
                aria-describedby="key-name-hint"
                onChange={(event) => {
                  setName(event.target.value);
                }}
              />
            </Field>
            <fieldset className="roles">
              <legend className="field">Role</legend>
              {ROLES.map(([value, title, text]) => (
                <label key={value} className="role">
                  <input
                    type="radio"
                    name="role"
                    checked={role === value}
                    onChange={() => {
                      setRole(value);
                    }}
                  />
                  <span>
                    <b>{title}</b>
                    <span className="muted">{text}</span>
                  </span>
                </label>
              ))}
            </fieldset>
          </div>
          <div className="dialog-buttons">
            <button type="button" className="button" onClick={onClose}>
              Cancel
            </button>
            <button type="submit" className="button primary">
              Continue
            </button>
          </div>
        </form>
      )}
    </Dialog>
  );
}

const article = (role: Role) => ({ READER: 'a reader', WRITER: 'a writer', ADMIN: 'an admin' })[role];
