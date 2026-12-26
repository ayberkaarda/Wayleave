import { useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { type SchemaVersion, useKeys, useSchema, useVersions } from '../api/queries';
import { useConsole, useTitle } from '../app/console';
import { SAMPLE_CHECKS, SAMPLE_DRAFT } from '../app/sample';
import { compareSchemas, countChanges, parseSchema } from '../model/schema';
import { Failed } from '../ui/Failed';
import { Message } from '../ui/Message';
import { formatTime } from '../ui/time';
import { changeWords } from './changeWords';
import { Definitions } from './Definitions';
import { loadDraft, saveDraft } from './draft';
import './SchemaPage.css';

/** The schema that answers every check now, and how it came to be. */
export function SchemaPage() {
  const { can, me, sample } = useConsole();
  const admin = can('ADMIN');
  const { data: schema, types, error, isPending, refetch } = useSchema();
  const [asText, setAsText] = useState(false);
  const navigate = useNavigate();
  const same = useMemo(() => compareSchemas(types, types), [types]);
  const hasDraft = useMemo(() => loadDraft(me.tenant).source !== null, [me.tenant]);
  useTitle('Schema');

  /** Opens a text in the editor, with the checks that are already there. */
  const edit = (source: string) => {
    const { samples } = loadDraft(me.tenant);
    saveDraft(me.tenant, { source, samples });
    void navigate('/schema/draft');
  };

  if (error) return <Failed error={error} what="The schema" retry={refetch} />;
  if (isPending) return <h1>Schema</h1>;
  if (schema === null) {
    return (
      <Message title="There is no schema yet" heading="h1">
        <p>A schema says which types there are and how a permission follows from relationships.</p>
        {admin && (
          <button
            type="button"
            className="button primary"
            onClick={() => {
              edit('type user {}\n');
            }}
          >
            Write the first version
          </button>
        )}
      </Message>
    );
  }

  return (
    <>
      <div className="head">
        <div>
          <h1>Version {schema.version} is in force</h1>
          <p className="lead">
            Since {formatTime(schema.createdAt)} UTC, revision {schema.revision}.
            {admin
              ? ' A new version is tried on real relationships before it is activated.'
              : ' Trying and activating a new version needs an admin key.'}
          </p>
        </div>
        {admin && (
          <div className="head-actions">
            <button
              type="button"
              className="button primary"
              onClick={() => {
                if (hasDraft) void navigate('/schema/draft');
                else edit(schema.source);
              }}
            >
              {hasDraft ? 'Go on with your draft' : 'Draft a new version'}
            </button>
          </div>
        )}
      </div>

      {admin && sample && schema.source !== SAMPLE_DRAFT && (
        <div className="offer">
          <p>
            <b>A draft to try.</b> Folders leave out blocked people, and owners of a folder can edit the
            documents in it. It comes with 24 sample checks.
          </p>
          <button
            type="button"
            className="button"
            onClick={() => {
              saveDraft(me.tenant, { source: SAMPLE_DRAFT, samples: SAMPLE_CHECKS });
              void navigate('/schema/preview');
            }}
          >
            Try the prepared draft
          </button>
        </div>
      )}

      <section className="panel">
        <div className="bar schema-bar">
          <h2>Types</h2>
          <button
            type="button"
            className="link"
            aria-pressed={asText}
            onClick={() => {
              setAsText(!asText);
            }}
          >
            {asText ? 'Show as types' : 'Show as text'}
          </button>
        </div>
        {asText ? <pre className="mono schema-text">{schema.source}</pre> : <Definitions types={same} />}
      </section>

      {admin && <History onEdit={edit} />}
    </>
  );
}

function History({ onEdit }: { onEdit: (source: string) => void }) {
  const query = useVersions(true);
  const versions = query.data?.pages.flatMap(({ items }) => items) ?? [];
  const [open, setOpen] = useState<number | null>(null);
  const { data: keys } = useKeys();

  return (
    <section className="section">
      <h2>Versions</h2>
      <div className="panel table history">
        {query.error ? (
          <Failed error={query.error} what="The versions" retry={query.refetch} />
        ) : (
          <ul aria-busy={query.isPending}>
            {query.isPending && <li className="history-row muted">Reading the versions</li>}
            {versions.map((version, index) => (
              <li key={version.version}>
                <Version
                  version={version}
                  author={keys?.items.find(({ id }) => id === version.createdBy)?.name ?? version.createdBy}
                  before={versions[index + 1]}
                  open={open === version.version}
                  onToggle={() => {
                    setOpen(open === version.version ? null : version.version);
                  }}
                  onEdit={onEdit}
                  inForce={index === 0}
                />
              </li>
            ))}
          </ul>
        )}
        {query.hasNextPage && (
          <div className="rows-end">
            <button
              type="button"
              className="link"
              disabled={query.isFetchingNextPage}
              onClick={() => void query.fetchNextPage()}
            >
              {query.isFetchingNextPage ? 'Loading' : 'Show older versions'}
            </button>
          </div>
        )}
      </div>
    </section>
  );
}

interface VersionProps {
  version: SchemaVersion;
  /** The name of the key, or its ID if the key is gone. */
  author: string;
  /** The one before it, unless that is not loaded yet. */
  before: SchemaVersion | undefined;
  inForce: boolean;
  open: boolean;
  onToggle: () => void;
  onEdit: (source: string) => void;
}

function Version({ version, author, before, inForce, open, onToggle, onEdit }: VersionProps) {
  const types = compareSchemas(parseSchema((before ?? version).source), parseSchema(version.source));
  const first = version.version === 1;
  const known = before !== undefined || first;
  return (
    <>
      <div className="history-row">
        <b>Version {version.version}</b>
        <span className="muted">
          {formatTime(version.createdAt)} UTC, revision {version.revision}, by{' '}
          <Link to={`/audit?actor=${encodeURIComponent(version.createdBy)}`} className="history-key">
            {author}
          </Link>
        </span>
        <button type="button" className="link" aria-expanded={open} onClick={onToggle}>
          {open ? 'Hide' : 'Show'} <span className="visually-hidden">version {version.version}</span>
        </button>
      </div>
      {open && (
        <div className="history-body">
          <p className="muted">
            {first ? 'The first version.' : known ? changeWords(countChanges(types), version.version) : ''}
          </p>
          <Definitions types={types} />
          {!inForce && (
            <button
              type="button"
              className="button"
              onClick={() => {
                onEdit(version.source);
              }}
            >
              Use as a draft
            </button>
          )}
        </div>
      )}
    </>
  );
}
