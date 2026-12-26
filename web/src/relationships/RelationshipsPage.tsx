import { type SyntheticEvent, useState } from 'react';
import { type RelationshipFilter, type RelationshipItem, useRelationships, useSchema } from '../api/queries';
import { useConsole, useTitle } from '../app/console';
import { count } from '../checks/words';
import { objectText, parseRelationship } from '../model/names';
import type { Type } from '../model/schema';
import { Fact } from '../ui/Fact';
import { Failed } from '../ui/Failed';
import { Mark } from '../ui/Mark';
import { SkeletonRows } from '../ui/SkeletonRows';
import { formatTime } from '../ui/time';
import { AddDialog } from './AddDialog';
import { DeleteDialog } from './DeleteDialog';
import './RelationshipsPage.css';

const NO_FILTER: RelationshipFilter = {
  objectType: '',
  objectId: '',
  relation: '',
  subjectType: '',
  subjectId: '',
};

export function RelationshipsPage() {
  const { can } = useConsole();
  const { types } = useSchema();
  const [filter, setFilter] = useState(NO_FILTER);
  const [adding, setAdding] = useState(false);
  const [deleting, setDeleting] = useState<string | null>(null);
  const [done, setDone] = useState<{ word: string; relationship: string; revision: number } | null>(null);
  const query = useRelationships(filter);
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  const mayWrite = can('WRITER');
  const filtered = Object.values(filter).some((value) => value !== '');
  useTitle('Relationships');

  return (
    <>
      <div className="head">
        <div>
          <h1>Relationships</h1>
          <p className="lead">
            The stored facts that every answer follows from, oldest first.
            {!mayWrite && ' This key can read them. Changing them needs a writer key.'}
          </p>
        </div>
        {mayWrite && (
          <div className="head-actions">
            <button
              type="button"
              className="button primary"
              onClick={() => {
                setAdding(true);
              }}
            >
              Add a relationship
            </button>
          </div>
        )}
      </div>

      <div role="status">
        {done && (
          <p className="written">
            <Mark kind="allow" size={22} />
            <span className="anywhere">
              {done.word} at revision <b>{done.revision}</b>:{' '}
              <span className="mono">
                <Fact text={done.relationship} />
              </span>
            </span>
          </p>
        )}
      </div>

      <Filters types={types} filter={filter} onFilter={setFilter} />

      <div className="panel table">
        {query.error ? (
          <Failed error={query.error} what="The relationships" retry={query.refetch} />
        ) : (
          <>
            <table
              className={mayWrite ? 'rows stacked relationships editable' : 'rows stacked relationships'}
            >
              <thead>
                <tr>
                  <th scope="col">Resource</th>
                  <th scope="col">Relation</th>
                  <th scope="col">Subject</th>
                  <th scope="col">Ends (UTC)</th>
                  {mayWrite && (
                    <th scope="col">
                      <span className="visually-hidden">Delete</span>
                    </th>
                  )}
                </tr>
              </thead>
              <tbody aria-busy={query.isPending}>
                {query.isPending && <SkeletonRows rows={12} columns={mayWrite ? 5 : 4} />}
                {items.map((item) => (
                  <Row key={item.relationship} item={item} onDelete={mayWrite ? setDeleting : null} />
                ))}
              </tbody>
            </table>
            <div className="rows-end">
              <span className="muted" role="status">
                {query.isPending
                  ? 'Reading the relationships'
                  : items.length === 0
                    ? filtered
                      ? 'No relationship matches the filter'
                      : 'There are no relationships yet'
                    : query.hasNextPage
                      ? `First ${items.length} shown`
                      : count(items.length, 'relationship')}
              </span>
              {query.hasNextPage && (
                <button
                  type="button"
                  className="link"
                  disabled={query.isFetchingNextPage}
                  onClick={() => void query.fetchNextPage()}
                >
                  {query.isFetchingNextPage ? 'Loading' : 'Show 50 more'}
                </button>
              )}
            </div>
          </>
        )}
      </div>

      {adding && (
        <AddDialog
          types={types}
          onClose={() => {
            setAdding(false);
          }}
          onAdded={(relationship, revision) => {
            setAdding(false);
            setDone({ word: 'Added', relationship, revision });
          }}
        />
      )}
      {deleting !== null && (
        <DeleteDialog
          relationship={deleting}
          onClose={() => {
            setDeleting(null);
          }}
          onDeleted={(revision) => {
            setDone({ word: 'Deleted', relationship: deleting, revision });
            setDeleting(null);
          }}
        />
      )}
    </>
  );
}

function Row({ item, onDelete }: { item: RelationshipItem; onDelete: ((text: string) => void) | null }) {
  const { resource, relation, subject, subjectRelation } = parseRelationship(item.relationship);
  return (
    <tr>
      <th scope="row">
        <b>{objectText(resource)}</b>
      </th>
      <td data-name="Relation">{relation}</td>
      <td data-name="Subject">
        {objectText(subject)}
        {subjectRelation !== null && <span className="muted">#{subjectRelation}</span>}
      </td>
      <td data-name="Ends">
        {item.expiresAt === null ? <span className="muted">Never</span> : formatTime(item.expiresAt)}
      </td>
      {onDelete && (
        <td className="end">
          <button
            type="button"
            className="link light"
            aria-label={`Delete ${item.relationship}`}
            onClick={() => {
              onDelete(item.relationship);
            }}
          >
            Delete
          </button>
        </td>
      )}
    </tr>
  );
}

interface FiltersProps {
  types: Type[];
  filter: RelationshipFilter;
  onFilter: (filter: RelationshipFilter) => void;
}

/** The lists take effect at once, the texts with Enter or when they are left: each filter is a new question. */
function Filters({ types, filter, onFilter }: FiltersProps) {
  const relations = types
    .filter(({ name }) => filter.objectType === '' || name === filter.objectType)
    .flatMap(({ members }) => members.filter(({ kind }) => kind === 'relation').map(({ name }) => name));
  const select = (name: 'objectType' | 'relation' | 'subjectType', label: string, options: string[]) => (
    <label className="field">
      {label}
      <select
        className="input"
        value={filter[name]}
        onChange={(event) => {
          onFilter({
            ...filter,
            ...(name === 'objectType' ? { relation: '' } : {}),
            [name]: event.target.value,
          });
        }}
      >
        <option value="">Any</option>
        {options.map((option) => (
          <option key={option}>{option}</option>
        ))}
      </select>
    </label>
  );
  const text = (name: 'objectId' | 'subjectId', label: string) => (
    <label className="field">
      {label}
      <input
        name={name}
        className="input"
        defaultValue={filter[name]}
        autoCapitalize="none"
        autoComplete="off"
        spellCheck={false}
        onBlur={(event) => {
          onFilter({ ...filter, [name]: event.target.value.trim() });
        }}
      />
    </label>
  );
  const names = types.map(({ name }) => name);
  return (
    <form
      className="filters"
      aria-label="Filter"
      onSubmit={(event: SyntheticEvent<HTMLFormElement>) => {
        event.preventDefault();
        const fields = new FormData(event.currentTarget);
        const value = (name: string) => (fields.get(name) as string).trim();
        onFilter({ ...filter, objectId: value('objectId'), subjectId: value('subjectId') });
      }}
    >
      {select('objectType', 'Resource type', names)}
      {text('objectId', 'Resource ID')}
      <div className="wide">{select('relation', 'Relation', [...new Set(relations)])}</div>
      {select('subjectType', 'Subject type', names)}
      {text('subjectId', 'Subject ID')}
      {/* Without a button, a form with two text fields is not sent with Enter. */}
      <button type="submit" className="visually-hidden" tabIndex={-1}>
        Filter
      </button>
    </form>
  );
}
