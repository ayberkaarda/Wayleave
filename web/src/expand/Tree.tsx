import { useState } from 'react';
import { Link } from 'react-router';
import { Rule } from '../ui/Rule';
import { Sign, type SignName } from '../ui/Sign';
import type { Branch } from './branch';
import './Tree.css';

const SIGNS: Record<Branch['kind'], SignName> = {
  one: 'relationship',
  any: 'union',
  all: 'union',
  except: 'exclusion',
  repeated: 'parent',
};

interface Props {
  branch: Branch;
  /** The permission and the resource that the whole tree is about, for the links to a check. */
  asked: { permission: string; resource: string };
}

/** Everybody behind a set. A part that is the only one goes on at the same level, so only real forks move inwards. */
export function Tree({ branch, asked }: Props) {
  const [only, ...rest] = branch.parts;
  const single = branch.kind === 'one' && only !== undefined && rest.length === 0;
  return (
    <>
      <div className="tree-head">
        <Sign name={branch.name.includes('->') ? 'parent' : SIGNS[branch.kind]} size={20} />
        <p className="anywhere">
          {branch.object === null ? (
            <span className="mono">
              <Rule text={branch.name} />
            </span>
          ) : (
            <>
              <b>{branch.object}</b> <span className="tree-name nowrap">{branch.name}</span>
            </>
          )}
          <span className="tree-kind muted">{words(branch)}</span>
        </p>
      </div>
      <div className="tree-body">
        {branch.subjects.length > 0 && <Subjects subjects={branch.subjects} asked={asked} />}
        {branch.nobody.length > 0 && (
          <p className="small muted anywhere">Nobody through {branch.nobody.join(', ')}</p>
        )}
      </div>
      {single && <Tree branch={only} asked={asked} />}
      {!single && branch.parts.length > 0 && (
        <ul className="tree-parts">
          {branch.parts.map((part, index) => (
            <li key={`${part.of} ${index}`} className={branch.kind === 'except' && index > 0 ? 'except' : ''}>
              {branch.kind === 'except' && index > 0 && <p className="tree-except">Except</p>}
              <Tree branch={part} asked={asked} />
            </li>
          ))}
        </ul>
      )}
    </>
  );
}

function words(branch: Branch): string {
  switch (branch.kind) {
    case 'any':
      return 'Everybody in any of these';
    case 'all':
      return 'Only who is in all of these';
    case 'except':
      return 'The first part, without the others';
    case 'repeated':
      return 'Already shown in full above';
    case 'one':
      return branch.subjects.length === 0 && branch.parts.length === 0 ? 'Nobody' : '';
  }
}

const SHOWN = 12;

function Subjects({ subjects, asked }: { subjects: string[]; asked: Props['asked'] }) {
  const [all, setAll] = useState(false);
  const shown = all ? subjects : subjects.slice(0, SHOWN);
  return (
    <ul className="tree-subjects">
      {shown.map((subject) => (
        <li key={subject}>
          <Link
            className="link light anywhere"
            aria-label={`Check ${subject}`}
            to={`/check?${new URLSearchParams({ subject, ...asked }).toString()}`}
          >
            {subject}
          </Link>
        </li>
      ))}
      {subjects.length > SHOWN && (
        <li>
          <button
            type="button"
            className="link"
            onClick={() => {
              setAll(!all);
            }}
          >
            {all ? 'Show fewer' : `Show ${subjects.length - SHOWN} more`}
          </button>
        </li>
      )}
    </ul>
  );
}
