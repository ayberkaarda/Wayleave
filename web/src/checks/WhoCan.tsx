import { useState } from 'react';
import type { Schemas } from '../api/client';
import { useReasons, useSubjects } from '../api/queries';
import { parseSet } from '../model/names';
import { findMember, subjectTypes, type Type } from '../model/schema';
import { Failed } from '../ui/Failed';
import { type MarkKind, Result } from '../ui/Mark';
import { SkeletonRows } from '../ui/SkeletonRows';
import { read } from './explanation';
import { count, inShort, type Question } from './words';
import './WhoCan.css';

interface Props {
  question: Question;
  types: Type[];
  onAsk: (subject: string) => void;
}

const STEP = 8;

/** Everybody who has the permission, with the reason for each. */
export function WhoCan({ question, types, onAsk }: Props) {
  const { resource, permission } = question;
  const type = typeOfSubjects(question.subject, types);
  const query = useSubjects(resource, permission, type);
  const [filter, setFilter] = useState('');
  const [limit, setLimit] = useState(STEP);

  const all = query.data?.pages.flatMap(({ items }) => items) ?? [];
  const wanted = filter.trim().toLowerCase();
  const matching = all.filter((subject) => subject.toLowerCase().includes(wanted));
  const shown = matching.slice(0, limit);
  const token = query.data?.pages[0]?.token ?? '';
  const revision = query.data?.pages[0]?.revision;
  const reasons = useReasons(shown, resource, permission, token);
  // Rows appear together with their reasons, so they do not grow afterwards.
  const ready = reasons.findIndex(({ isLoading }) => isLoading);
  const rows = ready < 0 ? shown : shown.slice(0, ready);
  const isRelation = findMember(types, parseSet(resource).object.type, permission)?.kind === 'relation';

  return (
    <section className="section">
      <div className="bar who-head">
        <h2>{isRelation ? `Who is ${permission} of ${resource}` : `Who can ${permission} ${resource}`}</h2>
        <label className="field who-filter">
          Filter
          <input
            className="input"
            value={filter}
            autoCapitalize="none"
            autoComplete="off"
            spellCheck={false}
            onChange={(event) => {
              setFilter(event.target.value);
              setLimit(STEP);
            }}
          />
        </label>
      </div>
      <div className="panel table">
        {query.error ? (
          <Failed error={query.error} what="The list" retry={query.refetch} />
        ) : (
          <>
            <table className="rows who">
              <thead>
                <tr>
                  <th scope="col">Subject</th>
                  <th scope="col">Result</th>
                  <th scope="col">Because</th>
                </tr>
              </thead>
              <tbody aria-busy={query.isPending}>
                {query.isPending && <SkeletonRows rows={STEP} columns={3} />}
                {rows.map((subject, index) => (
                  <Row
                    key={subject}
                    subject={subject}
                    current={subject === question.subject}
                    answer={reasons[index]?.data}
                    onAsk={onAsk}
                  />
                ))}
                {rows.length < shown.length && <SkeletonRows rows={shown.length - rows.length} columns={3} />}
              </tbody>
            </table>
            <div className="rows-end">
              <span className="muted" role="status">
                {query.isPending
                  ? 'Reading the list'
                  : summary(matching.length, shown.length, wanted !== '', query.hasNextPage, type)}
                {revision !== undefined && `, read at revision ${revision}`}
              </span>
              {matching.length > shown.length ? (
                <button
                  type="button"
                  className="link"
                  onClick={() => {
                    setLimit(limit + STEP);
                  }}
                >
                  Show {Math.min(STEP, matching.length - shown.length)} more
                </button>
              ) : query.hasNextPage ? (
                <button
                  type="button"
                  className="link"
                  disabled={query.isFetchingNextPage}
                  onClick={() => {
                    setLimit(limit + STEP);
                    void query.fetchNextPage();
                  }}
                >
                  {query.isFetchingNextPage ? 'Loading' : 'Load more'}
                </button>
              ) : (
                wanted !== '' &&
                matching.length === 0 && (
                  <button
                    type="button"
                    className="link"
                    onClick={() => {
                      setFilter('');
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
    </section>
  );
}

interface RowProps {
  subject: string;
  current: boolean;
  /** Missing if the check for the reason failed. The list has already said that the subject is allowed. */
  answer: Schemas['CheckResponse'] | undefined;
  onAsk: (subject: string) => void;
}

function Row({ subject, current, answer, onAsk }: RowProps) {
  // A write between the list and the check can change the result. The check is the later one.
  const mark: MarkKind = !answer || answer.allowed ? 'allow' : 'deny';
  return (
    <tr>
      <th scope="row">
        {current ? (
          <>
            <b className="who-current">{subject}</b> <span className="small muted">shown above</span>
          </>
        ) : (
          <button
            type="button"
            className="link anywhere"
            onClick={() => {
              onAsk(subject);
            }}
          >
            {subject}
          </button>
        )}
      </th>
      <td>
        <Result kind={mark} />
      </td>
      <td>{answer ? inShort(read(answer.explanation, subject)) : 'The reason could not be read'}</td>
    </tr>
  );
}

function summary(matching: number, shown: number, filtered: boolean, more: boolean, type: string): string {
  if (matching === 0) {
    if (more)
      return filtered ? 'No match so far, there are more to load' : 'Nobody so far, there are more to load';
    return filtered ? 'No match' : `Nobody of type ${type}`;
  }
  if (shown < matching || more) return `First ${shown} shown`;
  return filtered ? count(matching, 'match', 'matches') : `All ${count(matching, 'subject')} shown`;
}

/** The list is about single subjects. For a group this means what its members are. */
function typeOfSubjects(subject: string, types: Type[]): string {
  const { object, name } = parseSet(subject);
  if (name === '') return object.type;
  return subjectTypes(types)[0] ?? object.type;
}
