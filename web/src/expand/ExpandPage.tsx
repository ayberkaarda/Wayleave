import { type SyntheticEvent, useState } from 'react';
import { useSearchParams } from 'react-router';
import { Refused } from '../api/client';
import { useExpand, useSchema } from '../api/queries';
import { useConsole, useTitle } from '../app/console';
import { SAMPLE_QUESTION } from '../app/sample';
import { fittingPermission, PermissionSelect } from '../checks/PermissionSelect';
import { count } from '../checks/words';
import { isObject, parseObject } from '../model/names';
import type { Type } from '../model/schema';
import { Failed } from '../ui/Failed';
import { Message } from '../ui/Message';
import { branch, named } from './branch';
import { Tree } from './Tree';

interface Asked {
  permission: string;
  resource: string;
}

export function ExpandPage() {
  const { sample } = useConsole();
  const [query, setQuery] = useSearchParams();
  const { types } = useSchema();
  const [times, setTimes] = useState(0);
  useTitle('Expand');

  const [permission, resource] = [query.get('permission'), query.get('resource')];
  const asked: Asked | null =
    permission && resource
      ? { permission, resource }
      : sample
        ? { permission: SAMPLE_QUESTION.permission, resource: SAMPLE_QUESTION.resource }
        : null;

  return (
    <>
      <div className="head">
        <div>
          <h1>Expand</h1>
          <p className="lead">Everybody behind a permission, and what they are in it through.</p>
        </div>
      </div>
      <ExpandForm
        key={`${asked?.permission ?? ''} ${asked?.resource ?? ''}`}
        asked={asked}
        types={types}
        onAsk={(next) => {
          setTimes(times + 1);
          setQuery({ ...next });
        }}
      />
      {asked && <Expanded asked={asked} times={times} />}
    </>
  );
}

function Expanded({ asked, times }: { asked: Asked; times: number }) {
  const { data, error, isPending, refetch } = useExpand(asked, times);
  if (isPending) {
    return (
      <p className="muted" role="status">
        Reading the tree
      </p>
    );
  }
  if (error instanceof Refused) {
    return (
      <Message title="No answer">
        <p>
          {error.code === 'limit_exceeded'
            ? `The tree is larger than the service allows. ${error.message} A part of it would look like all of it, so nothing is shown.`
            : error.message}
        </p>
      </Message>
    );
  }
  if (error) return <Failed error={error} what="The tree" retry={refetch} />;
  const people = named(data.tree).size;
  return (
    <section aria-label="Tree">
      <div className="panel">
        <Tree branch={branch(data.tree)} asked={asked} />
      </div>
      <div className="facts">
        <span>
          Read at revision <b>{data.revision}</b>
        </span>
        <span className="muted">
          {count(people, 'subject is', 'subjects are')} named, also those that are taken out again
        </span>
      </div>
    </section>
  );
}

interface FormProps {
  asked: Asked | null;
  types: Type[];
  onAsk: (asked: Asked) => void;
}

function ExpandForm({ asked, types, onAsk }: FormProps) {
  const [resource, setResource] = useState(asked?.resource ?? '');
  const [permission, setPermission] = useState(asked?.permission ?? '');
  const [mistake, setMistake] = useState('');

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    const wrong = !isObject(resource.trim())
      ? 'Write the resource as type:id, for example document:roadmap.'
      : permission === ''
        ? 'Choose a permission.'
        : '';
    setMistake(wrong);
    if (wrong === '') onAsk({ permission, resource: resource.trim() });
  };

  return (
    <>
      <form className="ask short" onSubmit={submit} noValidate>
        <label className="field">
          Who can
          <PermissionSelect
            className="input"
            aria-describedby="expand-hint"
            types={types}
            type={parseObject(resource).type}
            value={permission}
            onChange={setPermission}
          />
        </label>
        <label className="field">
          this resource
          <input
            className="input"
            value={resource}
            placeholder="document:name"
            aria-describedby="expand-hint"
            aria-invalid={mistake !== '' && permission !== ''}
            autoCapitalize="none"
            autoComplete="off"
            spellCheck={false}
            onChange={(event) => {
              setResource(event.target.value);
              setPermission(fittingPermission(types, parseObject(event.target.value).type, permission));
            }}
          />
        </label>
        <button type="submit" className="button primary">
          Expand
        </button>
      </form>
      <p id="expand-hint" className="ask-hint small" style={{ marginBottom: '1.25rem' }}>
        {mistake && (
          <span className="field-error" role="alert">
            {mistake}
          </span>
        )}
      </p>
    </>
  );
}
