import { useState } from 'react';
import { type Key, useKeys } from '../api/queries';
import { useConsole, useTitle } from '../app/console';
import { count } from '../checks/words';
import { Failed } from '../ui/Failed';
import { SkeletonRows } from '../ui/SkeletonRows';
import { formatTime } from '../ui/time';
import { CreateKeyDialog } from './CreateKeyDialog';
import { RevokeKeyDialog } from './RevokeKeyDialog';
import './KeysPage.css';

export function KeysPage() {
  const { me } = useConsole();
  const { data, error, isPending, refetch } = useKeys();
  const [creating, setCreating] = useState(false);
  const [revoking, setRevoking] = useState<Key | null>(null);
  const keys = data?.items ?? [];
  useTitle('Keys');

  return (
    <>
      <div className="head">
        <div>
          <h1>Keys</h1>
          <p className="lead">
            Each application and each person has a key of their own, so the audit log can tell them apart.
          </p>
        </div>
        <div className="head-actions">
          <button
            type="button"
            className="button primary"
            onClick={() => {
              setCreating(true);
            }}
          >
            Create a key
          </button>
        </div>
      </div>
      <div className="panel table">
        {error ? (
          <Failed error={error} what="The keys" retry={refetch} />
        ) : (
          <>
            <table className="rows stacked keys">
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Role</th>
                  <th scope="col">Created (UTC)</th>
                  <th scope="col">ID</th>
                  <th scope="col">
                    <span className="visually-hidden">Revoke</span>
                  </th>
                </tr>
              </thead>
              <tbody aria-busy={isPending}>
                {isPending && <SkeletonRows rows={3} columns={5} />}
                {keys.map((key) => (
                  <tr key={key.id}>
                    <th scope="row">
                      <b>{key.name}</b>
                      {key.id === me.keyId && <span className="small muted"> this console</span>}
                    </th>
                    <td data-name="Role">{ROLE_NAMES[key.role]}</td>
                    <td data-name="Created">{formatTime(key.createdAt)}</td>
                    <td className="mono">{key.id}</td>
                    <td className="end">
                      <button
                        type="button"
                        className="link light"
                        aria-label={`Revoke ${key.name}`}
                        onClick={() => {
                          setRevoking(key);
                        }}
                      >
                        Revoke
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            <div className="rows-end">
              <span className="muted" role="status">
                {isPending ? 'Reading the keys' : count(keys.length, 'key works', 'keys work')}
              </span>
            </div>
          </>
        )}
      </div>
      {creating && (
        <CreateKeyDialog
          onClose={() => {
            setCreating(false);
          }}
        />
      )}
      {revoking && (
        <RevokeKeyDialog
          revoked={revoking}
          onClose={() => {
            setRevoking(null);
          }}
        />
      )}
    </>
  );
}

const ROLE_NAMES = { READER: 'Reader', WRITER: 'Writer', ADMIN: 'Admin' };
