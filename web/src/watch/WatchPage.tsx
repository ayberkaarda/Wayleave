import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { useConsole, useTitle } from '../app/console';
import { count } from '../checks/words';
import { Fact } from '../ui/Fact';
import { Sign } from '../ui/Sign';
import { formatTime } from '../ui/time';
import type { Change, Status, Write } from './stream';
import { useWatch } from './useWatch';
import './WatchPage.css';

/** Every write of the tenant as it happens. The stream rests while the page is closed and then goes on without a gap. */
export function WatchPage() {
  const { can } = useConsole();
  const { watch, status, writes, dropped, revision } = useWatch();
  useTitle('Watch');

  useEffect(() => {
    watch.start();
    return watch.stop;
  }, [watch]);

  return (
    <>
      <div className="head">
        <div>
          <h1>Watch</h1>
          <p className="lead">
            Every write as it happens, in order. After a break it goes on where it stopped.
          </p>
        </div>
      </div>

      <div className="panel table">
        <div className="bar watch-bar">
          <StatusLine status={status} revision={revision} />
          <Action status={status} watch={watch} hasPosition={revision !== null} />
        </div>
        {writes.length === 0 ? (
          <div className="watch-empty">
            <Sign name="watch" size={40} />
            <p className="muted">
              {status.name === 'live'
                ? 'Nothing was written since this page began to listen.'
                : 'No write has arrived yet.'}
            </p>
            {can('WRITER') && (
              <Link to="/relationships" className="link">
                Change a relationship
              </Link>
            )}
          </div>
        ) : (
          <ol className="writes">
            {writes.map((write) => (
              <li key={write.revision}>
                <WriteRow write={write} />
              </li>
            ))}
          </ol>
        )}
        {dropped > 0 && (
          <p className="rows-end muted">
            The {writes.length} latest writes are shown. {count(dropped, 'older one was', 'older ones were')}{' '}
            dropped.
          </p>
        )}
      </div>
    </>
  );
}

function StatusLine({ status, revision }: { status: Status; revision: number | null }) {
  const upTo = revision === null ? '' : ` Everything up to revision ${revision} has arrived.`;
  const [word, text] = ((): [string, string] => {
    switch (status.name) {
      case 'connecting':
        return ['Connecting', upTo];
      case 'live':
        return ['Live', upTo];
      case 'paused':
        return ['Paused', `${upTo} It will go on from there.`];
      case 'lost':
        return ['Connection lost', `${status.reason} Trying again.${upTo}`];
      case 'ended':
        return [
          'Stopped',
          status.gap ? `${status.reason} What was written since then is in the audit log.` : status.reason,
        ];
    }
  })();
  return (
    <p className="watch-status">
      <span className={`watch-dot ${status.name}`} aria-hidden="true" />
      <span className="anywhere">
        <b role="status">{word}</b> <span className="muted">{text}</span>
      </span>
    </p>
  );
}

interface ActionProps {
  status: Status;
  watch: ReturnType<typeof useWatch>['watch'];
  hasPosition: boolean;
}

function Action({ status, watch, hasPosition }: ActionProps) {
  if (status.name === 'paused') return <Button onClick={watch.resume}>Go on</Button>;
  if (status.name === 'lost') return <Button onClick={watch.resume}>Try now</Button>;
  if (status.name === 'ended') return <Button onClick={watch.restart}>Start from now</Button>;
  // Without a position there is nothing to go on from, so a pause would lose what happens meanwhile.
  if (!hasPosition) return null;
  return <Button onClick={watch.pause}>Pause</Button>;
}

const Button = ({ onClick, children }: { onClick: () => void; children: string }) => (
  <button type="button" className="button watch-action" onClick={onClick}>
    {children}
  </button>
);

const SHOWN = 5;

function WriteRow({ write }: { write: Write }) {
  const [all, setAll] = useState(false);
  const shown = all ? write.changes : write.changes.slice(0, SHOWN);
  return (
    <>
      <p className="write-when">
        <b>Revision {write.revision}</b>
        <span className="muted small">{formatTime(write.at)} UTC</span>
      </p>
      <ul className="write-changes">
        {write.schemaVersion !== null && (
          <li>
            <Sign name="schema" size={18} />
            <span>Version {write.schemaVersion} of the schema was put in force</span>
          </li>
        )}
        {shown.map((change) => (
          <li key={`${change.operation} ${change.relationship}`}>
            <ChangeLine change={change} />
          </li>
        ))}
        {write.changes.length > SHOWN && (
          <li>
            <button
              type="button"
              className="link"
              onClick={() => {
                setAll(!all);
              }}
            >
              {all ? 'Show fewer' : `Show all ${write.changes.length} changes`}
            </button>
          </li>
        )}
      </ul>
    </>
  );
}

function ChangeLine({ change: { operation, relationship, expiresAt } }: { change: Change }) {
  return (
    <>
      <span className={operation === 'CREATED' ? 'change-word' : 'change-word gone'}>
        {operation === 'CREATED' ? 'Added' : 'Deleted'}
      </span>
      <span className="anywhere">
        <span className="mono">
          <Fact text={relationship} />
        </span>
        {operation === 'CREATED' && expiresAt !== null && (
          <span className="muted small"> ends {formatTime(expiresAt)} UTC</span>
        )}
      </span>
    </>
  );
}
