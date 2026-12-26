import type { SyntheticEvent } from 'react';
import { useSearchParams } from 'react-router';
import { type AuditEntry, type AuditFilter, useAudit, useKeys } from '../api/queries';
import { useTitle } from '../app/console';
import { count } from '../checks/words';
import { Fact } from '../ui/Fact';
import { Failed } from '../ui/Failed';
import { SkeletonRows } from '../ui/SkeletonRows';
import { formatTime } from '../ui/time';
import './AuditPage.css';

const ACTIONS: Record<AuditEntry['action'], string> = {
  RELATIONSHIP_CREATED: 'Relationship added',
  RELATIONSHIP_DELETED: 'Relationship deleted',
  RELATIONSHIP_EXPIRED: 'Relationship ended',
  SCHEMA_ACTIVATED: 'Schema activated',
  KEY_CREATED: 'Key created',
  KEY_REVOKED: 'Key revoked',
};

/** Changes that no key made. */
const OTHERS: Record<string, string> = { expiry: 'Reached its end', operator: 'Operator' };

/** The filter is a part of the address, so a view of the log can be linked and reloaded. */
export function AuditPage() {
  const [address, setAddress] = useSearchParams();
  const action = address.get('action') ?? '';
  const filter: AuditFilter = {
    resource: address.get('resource') ?? '',
    subject: address.get('subject') ?? '',
    actor: address.get('actor') ?? '',
    action: action in ACTIONS ? (action as AuditEntry['action']) : '',
  };
  const query = useAudit(filter);
  const entries = query.data?.pages.flatMap(({ items }) => items) ?? [];
  const filtered = Object.values(filter).some((value) => value !== '');
  useTitle('Audit log');

  const change = (part: Partial<AuditFilter>) => {
    const next = Object.entries({ ...filter, ...part }).filter(([, value]) => value !== '');
    setAddress(Object.fromEntries(next), { replace: true });
  };

  return (
    <>
      <div className="head">
        <div>
          <h1>Audit log</h1>
          <p className="lead">
            Every change and the key that made it, newest first. The database writes it, and nobody can edit
            it.
          </p>
        </div>
      </div>
      <Filters filter={filter} onChange={change} />
      <div className="panel table">
        {query.error ? (
          <Failed error={query.error} what="The audit log" retry={query.refetch} />
        ) : (
          <>
            <table className="rows stacked audit">
              <thead>
                <tr>
                  <th scope="col">Time (UTC)</th>
                  <th scope="col">Change</th>
                  <th scope="col">What</th>
                  <th scope="col">Key</th>
                  <th scope="col" className="end">
                    Revision
                  </th>
                </tr>
              </thead>
              <tbody aria-busy={query.isPending}>
                {query.isPending && <SkeletonRows rows={12} columns={5} />}
                {entries.map((entry) => (
                  <Row
                    key={entry.id}
                    entry={entry}
                    onActor={() => {
                      change({ actor: entry.actor });
                    }}
                  />
                ))}
              </tbody>
            </table>
            <div className="rows-end">
              <span className="muted" role="status">
                {query.isPending
                  ? 'Reading the log'
                  : entries.length === 0
                    ? filtered
                      ? 'No entry matches the filter'
                      : 'The log is empty'
                    : query.hasNextPage
                      ? `Latest ${entries.length} shown`
                      : count(entries.length, 'entry', 'entries')}
              </span>
              {query.hasNextPage ? (
                <button
                  type="button"
                  className="link"
                  disabled={query.isFetchingNextPage}
                  onClick={() => void query.fetchNextPage()}
                >
                  {query.isFetchingNextPage ? 'Loading' : 'Show 50 more'}
                </button>
              ) : (
                filtered && (
                  <button
                    type="button"
                    className="link"
                    onClick={() => {
                      change({ resource: '', subject: '', actor: '', action: '' });
                    }}
                  >
                    Clear the filter
                  </button>
                )
              )}
            </div>
          </>
        )}
      </div>
    </>
  );
}

function Row({ entry, onActor }: { entry: AuditEntry; onActor: () => void }) {
  const actor = entry.actorName ?? OTHERS[entry.actor] ?? entry.actor;
  return (
    <tr>
      <td className="audit-time">{formatTime(entry.at)}</td>
      <th scope="row">
        <b>{ACTIONS[entry.action]}</b>
      </th>
      <td>
        <span className={entry.relationship === null ? '' : 'mono'}>
          {entry.relationship === null ? entry.detail : <Fact text={entry.relationship} />}
        </span>
        {entry.expiresAt !== null && (
          <span className="small muted audit-end">Ends {formatTime(entry.expiresAt)} UTC</span>
        )}
      </td>
      <td data-name="By">
        <button
          type="button"
          className="link light"
          aria-label={`Only changes by ${actor}`}
          onClick={onActor}
        >
          {actor}
        </button>
      </td>
      <td className="end" data-name="Revision">
        {entry.revision ?? <span className="muted">None</span>}
      </td>
    </tr>
  );
}

interface FiltersProps {
  filter: AuditFilter;
  onChange: (part: Partial<AuditFilter>) => void;
}

function Filters({ filter, onChange }: FiltersProps) {
  const { data } = useKeys();
  const keys = data?.items ?? [];
  const known = filter.actor === '' || filter.actor in OTHERS || keys.some(({ id }) => id === filter.actor);
  const text = (name: 'resource' | 'subject', label: string, example: string) => (
    <label className="field">
      {label}
      <input
        // A cleared filter must empty the field as well.
        key={filter[name]}
        name={name}
        className="input"
        defaultValue={filter[name]}
        placeholder={example}
        autoCapitalize="none"
        autoComplete="off"
        spellCheck={false}
        onBlur={(event) => {
          if (event.target.value.trim() !== filter[name]) onChange({ [name]: event.target.value.trim() });
        }}
      />
    </label>
  );
  return (
    <form
      className="filters audit-filters"
      aria-label="Filter"
      onSubmit={(event: SyntheticEvent<HTMLFormElement>) => {
        event.preventDefault();
        const fields = new FormData(event.currentTarget);
        const value = (name: string) => (fields.get(name) as string).trim();
        onChange({ resource: value('resource'), subject: value('subject') });
      }}
    >
      <label className="field">
        Change
        <select
          className="input"
          value={filter.action}
          onChange={(event) => {
            onChange({ action: event.target.value as AuditFilter['action'] });
          }}
        >
          <option value="">Any</option>
          {Object.entries(ACTIONS).map(([value, name]) => (
            <option key={value} value={value}>
              {name}
            </option>
          ))}
        </select>
      </label>
      <label className="field">
        Key
        <select
          className="input"
          value={filter.actor}
          onChange={(event) => {
            onChange({ actor: event.target.value });
          }}
        >
          <option value="">Any</option>
          {!known && <option value={filter.actor}>{filter.actor}</option>}
          {keys.map(({ id, name }) => (
            <option key={id} value={id}>
              {name}
            </option>
          ))}
          <option value="expiry">None, it reached its end</option>
          <option value="operator">Operator</option>
        </select>
      </label>
      {text('resource', 'Resource', 'document:roadmap')}
      {text('subject', 'Subject', 'user:mira')}
      <button type="submit" className="visually-hidden" tabIndex={-1}>
        Filter
      </button>
    </form>
  );
}
