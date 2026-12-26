import { type SyntheticEvent, useState } from 'react';
import type { Consistency } from '../api/queries';
import { useConsole } from '../app/console';
import { isObject, isSubject, parseObject } from '../model/names';
import type { Type } from '../model/schema';
import { useNarrow } from '../ui/useMedia';
import { PermissionSelect, fittingPermission } from './PermissionSelect';
import type { Question } from './words';
import './QuestionForm.css';

interface Props {
  question: Question | null;
  consistency: Consistency;
  types: Type[];
  onAsk: (question: Question, consistency: Consistency) => void;
}

const MODES = [
  ['FULL', 'Fully consistent'],
  ['AT_LEAST', 'At least as fresh as a token'],
  ['MINIMIZE_LATENCY', 'Minimize latency'],
] as const;

const EMPTY: Question = { subject: '', permission: '', resource: '' };

/** The question as one sentence. On a phone it is folded to a line as soon as there is an answer below it. */
export function QuestionForm({ question, consistency, types, onAsk }: Props) {
  const { lastWrite } = useConsole();
  const [draft, setDraft] = useState(question ?? EMPTY);
  const [mode, setMode] = useState<Consistency['mode']>(consistency.mode);
  const [token, setToken] = useState(consistency.token ?? lastWrite?.token ?? '');
  const [mistake, setMistake] = useState<{ field: string; text: string } | null>(null);
  const [open, setOpen] = useState(question === null);
  const narrow = useNarrow();

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    const asked = {
      subject: draft.subject.trim(),
      permission: draft.permission,
      resource: draft.resource.trim(),
    };
    const wrong = !isSubject(asked.subject)
      ? { field: 'subject', text: 'Write the subject as type:id, for example user:mira.' }
      : asked.permission === ''
        ? { field: 'permission', text: 'Choose what the subject wants to do.' }
        : !isObject(asked.resource)
          ? { field: 'resource', text: 'Write the resource as type:id, for example document:roadmap.' }
          : mode === 'AT_LEAST' && token.trim() === ''
            ? { field: 'token', text: 'Enter the token that a write returned.' }
            : null;
    setMistake(wrong);
    if (wrong) {
      document.getElementById(`ask-${wrong.field}`)?.focus();
      return;
    }
    setOpen(false);
    onAsk(asked, mode === 'AT_LEAST' ? { mode, token: token.trim() } : { mode });
  };

  const field = (name: string) => ({
    id: `ask-${name}`,
    className: 'input',
    'aria-invalid': mistake?.field === name,
    'aria-describedby': 'ask-hint',
    autoCapitalize: 'none',
    autoComplete: 'off',
    spellCheck: false,
  });

  return (
    <>
      {question && narrow && (
        <div className="ask-line">
          <span className="anywhere">
            <b>{question.subject}</b> {question.permission} <b>{question.resource}</b>
          </span>
          <button
            type="button"
            className="link"
            aria-expanded={open}
            onClick={() => {
              setOpen(!open);
            }}
          >
            {open ? 'Close' : 'Change'}
          </button>
        </div>
      )}
      <form className="ask" hidden={narrow && !open} onSubmit={submit} noValidate>
        <label className="field">
          Can this subject
          <input
            {...field('subject')}
            value={draft.subject}
            placeholder="user:name"
            onChange={(event) => {
              setDraft({ ...draft, subject: event.target.value });
            }}
          />
        </label>
        <label className="field">
          do this
          <PermissionSelect
            {...field('permission')}
            types={types}
            type={parseObject(draft.resource).type}
            value={draft.permission}
            onChange={(permission) => {
              setDraft({ ...draft, permission });
            }}
          />
        </label>
        <label className="field">
          to this resource
          <input
            {...field('resource')}
            value={draft.resource}
            placeholder="document:name"
            onChange={(event) => {
              const resource = event.target.value;
              const permission = fittingPermission(types, parseObject(resource).type, draft.permission);
              setDraft({ ...draft, resource, permission });
            }}
          />
        </label>
        <label className="field">
          Consistency
          <select
            id="ask-mode"
            className="input"
            value={mode}
            onChange={(event) => {
              setMode(event.target.value as Consistency['mode']);
            }}
          >
            {MODES.map(([value, name]) => (
              <option key={value} value={value}>
                {name}
              </option>
            ))}
          </select>
        </label>
        <button type="submit" className="button primary">
          Check
        </button>
        {mode === 'AT_LEAST' && (
          <label className="field ask-token">
            Token
            <input
              {...field('token')}
              className="input mono"
              value={token}
              placeholder="wt_"
              onChange={(event) => {
                setToken(event.target.value);
              }}
            />
          </label>
        )}
      </form>
      <p id="ask-hint" className="ask-hint small" hidden={narrow && !open}>
        {mistake ? (
          <span className="field-error" role="alert">
            {mistake.text}
          </span>
        ) : (
          <span className="muted">{hint(mode, token, lastWrite)}</span>
        )}
      </p>
    </>
  );
}

function hint(
  mode: Consistency['mode'],
  token: string,
  lastWrite: { token: string; revision: number } | null,
): string {
  switch (mode) {
    case 'FULL':
      return 'Uses the latest state.';
    case 'AT_LEAST':
      return lastWrite && token === lastWrite.token
        ? `From your last write, at revision ${lastWrite.revision}.`
        : 'Every write returns a token. The check sees at least that write.';
    case 'MINIMIZE_LATENCY':
      return 'May use a state that is a few seconds old. For lists and menus.';
  }
}
