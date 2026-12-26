import { type SyntheticEvent, useState } from 'react';
import { isObject, isSubject, parseObject } from '../model/names';
import { findType, type Type } from '../model/schema';
import { Fact } from '../ui/Fact';
import { Dialog } from '../ui/Dialog';
import { Field } from '../ui/Field';
import { formatTime, parseTime } from '../ui/time';
import { useWrite } from './useWrite';
import { WriteNote } from './WriteNote';

interface Props {
  types: Type[];
  onClose: () => void;
  onAdded: (relationship: string, revision: number) => void;
}

interface Draft {
  resource: string;
  relation: string;
  subject: string;
  end: string;
}

/** Two steps: what is stored, and a last look at it before it gives access. */
export function AddDialog({ types, onClose, onAdded }: Props) {
  const [draft, setDraft] = useState<Draft>({ resource: '', relation: '', subject: '', end: '' });
  const [confirming, setConfirming] = useState(false);
  const relationship = `${draft.resource.trim()}#${draft.relation}@${draft.subject.trim()}`;
  const end = parseTime(draft.end);
  const { state, write, reset } = useWrite((revision) => {
    onAdded(relationship, revision);
  });
  const busy = state.name === 'busy';

  return (
    <Dialog titleId="add-title" locked={busy} onDismiss={onClose}>
      {confirming ? (
        <>
          <h2 id="add-title">Add this relationship?</h2>
          <p>
            {draft.subject.trim()} becomes {draft.relation} of {draft.resource.trim()}.
          </p>
          <div className="dialog-subject">
            <p className="mono">
              <Fact text={relationship} />
            </p>
            <p className="muted small">
              {end ? `Ends on ${formatTime(end.getTime())} UTC` : 'Does not end by itself'}
            </p>
          </div>
          <WriteNote state={state} what="added" calm="Checks use it as soon as it is added." />
          <div className="dialog-buttons">
            <button
              type="button"
              className="button"
              disabled={busy}
              onClick={() => {
                if (state.name === 'unknown') onClose();
                else {
                  reset();
                  setConfirming(false);
                }
              }}
            >
              {state.name === 'unknown' ? 'Close' : 'Back'}
            </button>
            {state.name !== 'unknown' && (
              <button
                type="button"
                className="button primary"
                autoFocus
                disabled={busy}
                onClick={() => {
                  void write({
                    operation: 'CREATE',
                    relationship,
                    ...(end ? { expiresAt: end.toISOString() } : {}),
                  });
                }}
              >
                {busy ? 'Adding' : 'Add relationship'}
              </button>
            )}
          </div>
        </>
      ) : (
        <Form
          draft={draft}
          types={types}
          onChange={setDraft}
          onClose={onClose}
          onNext={() => {
            setConfirming(true);
          }}
        />
      )}
    </Dialog>
  );
}

interface FormProps {
  draft: Draft;
  types: Type[];
  onChange: (draft: Draft) => void;
  onClose: () => void;
  onNext: () => void;
}

function Form({ draft, types, onChange, onClose, onNext }: FormProps) {
  const [checked, setChecked] = useState(false);
  const relations = relationsOf(types, draft.resource);
  const accepted = relations.find(({ name }) => name === draft.relation)?.text;
  const [now] = useState(Date.now);
  const end = parseTime(draft.end);
  const mistakes = {
    resource: isObject(draft.resource.trim()) ? '' : 'Write it as type:id, for example document:roadmap.',
    relation: draft.relation === '' ? 'Choose a relation.' : '',
    subject: isSubject(draft.subject.trim()) ? '' : 'Write it as type:id, for example user:mira.',
    end: draft.end !== '' && (!end || end.getTime() <= now) ? 'Choose a time that is still to come.' : '',
  };

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    setChecked(true);
    const first = Object.entries(mistakes).find(([, mistake]) => mistake !== '');
    if (first) document.getElementById(`add-${first[0]}`)?.focus();
    else onNext();
  };

  const field = (name: keyof typeof mistakes) => ({
    id: `add-${name}`,
    className: 'input',
    'aria-invalid': checked && mistakes[name] !== '',
    'aria-describedby': `add-${name}-hint`,
    autoCapitalize: 'none',
    autoComplete: 'off',
    spellCheck: false,
  });
  const around = (name: keyof typeof mistakes, text = '') => {
    const wrong = checked && mistakes[name] !== '';
    return { id: `add-${name}`, wrong, hint: wrong ? mistakes[name] : text };
  };

  return (
    <form onSubmit={submit} noValidate>
      <h2 id="add-title">Add a relationship</h2>
      <div className="dialog-fields">
        <Field label="Resource" {...around('resource')}>
          <input
            {...field('resource')}
            value={draft.resource}
            placeholder="document:roadmap"
            onChange={(event) => {
              const resource = event.target.value;
              const fits = relationsOf(types, resource).some(({ name }) => name === draft.relation);
              onChange({ ...draft, resource, relation: fits ? draft.relation : '' });
            }}
          />
        </Field>
        <Field label="Relation" {...around('relation')}>
          <select
            {...field('relation')}
            value={draft.relation}
            onChange={(event) => {
              onChange({ ...draft, relation: event.target.value });
            }}
          >
            <option value="">{relations.length === 0 ? 'Enter a resource first' : 'Choose'}</option>
            {relations.map(({ name }) => (
              <option key={name} value={name}>
                {name}
              </option>
            ))}
          </select>
        </Field>
        <Field label="Subject" {...around('subject', accepted ? `Accepts ${accepted}` : '')}>
          <input
            {...field('subject')}
            value={draft.subject}
            placeholder="user:mira"
            onChange={(event) => {
              onChange({ ...draft, subject: event.target.value });
            }}
          />
        </Field>
        <Field label="Ends at (UTC), optional" {...around('end')}>
          <input
            {...field('end')}
            type="datetime-local"
            value={draft.end}
            onChange={(event) => {
              onChange({ ...draft, end: event.target.value });
            }}
          />
        </Field>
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
  );
}

const relationsOf = (types: Type[], resource: string) =>
  findType(types, parseObject(resource).type)?.members.filter(({ kind }) => kind === 'relation') ?? [];
