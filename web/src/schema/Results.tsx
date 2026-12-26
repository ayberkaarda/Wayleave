import type { Compared } from './reasons';
import { markOf } from './reasons';
import { Mark, Result, resultWord } from '../ui/Mark';
import { parseObject } from '../model/names';
import './Results.css';

const MOST_COLUMNS = 5;

/** The samples as subjects by questions, or null if that would be too wide or full of holes. */
export function toGrid(checks: Compared[]) {
  const subjects = [...new Set(checks.map(({ subject }) => subject))];
  const columns = [...new Map(checks.map((check) => [columnOf(check), check])).entries()].map(
    ([key, { permission, resource }]) => ({ key, permission, resource }),
  );
  if (columns.length > MOST_COLUMNS || checks.length * 2 < subjects.length * columns.length) return null;
  const short = columns.map(({ permission, resource }) => `${permission} ${parseObject(resource).id}`);
  const unique = new Set(short).size === short.length;
  const cells = new Map(checks.map((check) => [`${check.subject} ${columnOf(check)}`, check]));
  return {
    columns: columns.map(({ key, permission, resource }, index) => ({
      key,
      name: unique ? (short[index] ?? '') : `${permission} ${resource}`,
    })),
    rows: subjects.map((subject) => ({
      subject,
      cells: columns.map(({ key }) => cells.get(`${subject} ${key}`) ?? null),
    })),
  };
}

const columnOf = ({ permission, resource }: Compared) => `${permission} ${resource}`;

export function ResultGrid({ grid }: { grid: NonNullable<ReturnType<typeof toGrid>> }) {
  return (
    <table className="rows results">
      <thead>
        <tr>
          <th scope="col">Subject</th>
          {grid.columns.map(({ key, name }) => (
            <th key={key} scope="col">
              {name}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {grid.rows.map(({ subject, cells }) => (
          <tr key={subject}>
            <th scope="row">
              <b>{subject}</b>
            </th>
            {cells.map((check, index) => (
              <td key={grid.columns[index]?.key}>{check ? <Cell check={check} /> : <NotAsked />}</td>
            ))}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function Cell({ check: { changed, before, after } }: { check: Compared }) {
  const mark = markOf(after.answer);
  if (!changed) {
    return (
      <div className="result-cell">
        <Mark kind={mark} size={18} plain />
        {resultWord(mark)}
      </div>
    );
  }
  return (
    <div className={`result-cell changed ${mark}`}>
      <Mark kind={mark} size={22} />
      <b>{resultWord(mark)}</b>
      <span className="result-was">was {resultWord(markOf(before.answer))}</span>
    </div>
  );
}

const NotAsked = () => <div className="result-cell">Not asked</div>;

/** The results that change, one below the other. */
export function ChangeList({ checks }: { checks: Compared[] }) {
  return (
    <ul className="changes">
      {checks
        .filter(({ changed }) => changed)
        .map(({ subject, permission, resource, before, after }) => (
          <li key={`${subject} ${permission} ${resource}`}>
            <span className="anywhere">
              <b>{subject}</b> {permission} {resource}
            </span>
            <span className="changes-to">
              <span className="muted">from {resultWord(markOf(before.answer))} to</span>
              <Result kind={markOf(after.answer)} />
            </span>
          </li>
        ))}
    </ul>
  );
}

/** What stays the same, by subject. */
export function SameList({ checks }: { checks: Compared[] }) {
  const same = checks.filter(({ changed }) => !changed);
  const subjects = [...new Set(same.map(({ subject }) => subject))];
  return (
    <ul className="changes same">
      {subjects.map((subject) => (
        <li key={subject}>
          <b className="anywhere">{subject}</b>
          {(['ALLOWED', 'DENIED', 'ERROR'] as const).map((answer) => {
            const questions = same.filter((one) => one.subject === subject && one.after.answer === answer);
            return (
              questions.length > 0 && (
                <p key={answer} className="muted anywhere">
                  {resultWord(markOf(answer))}: {questions.map(columnOf).join(', ')}
                </p>
              )
            );
          })}
        </li>
      ))}
    </ul>
  );
}
