import { type ReactNode, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router';
import { Refused, type Schemas } from '../api/client';
import { useRefresh, useSchema } from '../api/queries';
import { useConsole, useTitle } from '../app/console';
import { compareSchemas, countChanges, parseSchema, type TypeChange } from '../model/schema';
import { Fact } from '../ui/Fact';
import { Failed } from '../ui/Failed';
import { Mark } from '../ui/Mark';
import { Message } from '../ui/Message';
import { useNarrow } from '../ui/useMedia';
import { ActivateDialog } from './ActivateDialog';
import { changeWords } from './changeWords';
import { Definitions } from './Definitions';
import { loadDraft, saveDraft } from './draft';
import { Pieces } from './Pieces';
import { reasonsFor } from './reasons';
import { ChangeList, ResultGrid, SameList, toGrid } from './Results';
import { useNewPreview, usePreview } from './usePreview';
import './PreviewPage.css';

type Preview = Schemas['Preview'];

/** What a draft would change, before it does. */
export function PreviewPage() {
  const { me } = useConsole();
  const [{ source, samples }] = useState(() => loadDraft(me.tenant));
  const preview = usePreview(source, samples);
  const schema = useSchema();
  const again = useNewPreview();
  useTitle('Preview of a schema');

  if (source === null) {
    return (
      <Message title="There is no draft" heading="h1">
        <Link to="/schema" className="link">
          Go to the schema in force
        </Link>
      </Message>
    );
  }
  if (preview.error instanceof Refused && preview.error.code === 'invalid_schema') {
    return (
      <Message title="The draft cannot be used yet" heading="h1">
        <ul>
          {preview.error.mistakes.map(({ line, message }) => (
            <li key={`${line} ${message}`}>
              Line {line}: {message}
            </li>
          ))}
        </ul>
        <Link to="/schema/draft" className="button primary">
          Change the draft
        </Link>
      </Message>
    );
  }
  const error = preview.error ?? schema.error;
  if (error) {
    return (
      <Failed
        error={error}
        what="The comparison"
        retry={() => {
          void preview.refetch();
          void schema.refetch();
        }}
      />
    );
  }
  if (!preview.data || schema.data === undefined) return <h1>Comparing the versions</h1>;
  return (
    <Compared
      preview={preview.data}
      source={source}
      inForce={schema.data}
      onPreviewAgain={async () => {
        await schema.refetch();
        await again(source, samples);
      }}
    />
  );
}

interface ComparedProps {
  preview: Preview;
  source: string;
  inForce: { version: number; source: string } | null;
  onPreviewAgain: () => Promise<void>;
}

function Compared({ preview, source, inForce, onPreviewAgain }: ComparedProps) {
  const { me } = useConsole();
  const refresh = useRefresh();
  const [dialog, setDialog] = useState(false);
  /** Kept as it was when the version was activated: from then on, a comparison would show no difference. */
  const [done, setDone] = useState<{ version: number; preview: Preview; types: TypeChange[] } | null>(null);
  const heading = useRef<HTMLHeadingElement>(null);

  const types = useMemo(
    () => compareSchemas(parseSchema(inForce?.source ?? ''), parseSchema(source)),
    [inForce, source],
  );
  const shown = done ?? { preview, types };
  const { checks, changed, misfits } = shown.preview;
  const before = shown.preview.version;
  const version = done?.version ?? before + 1;
  // Somebody activated another version between the two answers, so the difference would be about the wrong one.
  const outdated = !done && (inForce?.version ?? 0) !== before;

  return (
    <>
      <div className="head">
        <div>
          <h1 ref={heading} tabIndex={-1} className={done ? 'done' : ''}>
            {done && <Mark kind="allow" size={40} />}
            {done ? `Version ${version} is active` : title(preview, version)}
          </h1>
          <p className="lead" role="status">
            {done ? doneText(done.preview) : subtitle(preview, version)}
          </p>
        </div>
        <div className="head-actions">
          {done ? (
            <Link to="/audit?action=SCHEMA_ACTIVATED" className="button">
              Open audit log
            </Link>
          ) : (
            <>
              <Link to="/schema/draft" className="button">
                Change the draft
              </Link>
              {misfits.length === 0 && !outdated && (
                <button
                  type="button"
                  className="button primary activate"
                  onClick={() => {
                    setDialog(true);
                  }}
                >
                  Activate version {version}
                </button>
              )}
              {outdated && (
                <button
                  type="button"
                  className="button primary activate"
                  onClick={() => void onPreviewAgain()}
                >
                  Compare again
                </button>
              )}
            </>
          )}
        </div>
      </div>

      {misfits.length > 0 && (
        <section className="panel">
          <h2>Relationships that do not fit</h2>
          <p className="muted misfits-note">One example of each kind. There can be more of the same kind.</p>
          <ul className="changes">
            {misfits.map((misfit) => (
              <li key={misfit}>
                <Misfit text={misfit} />
              </li>
            ))}
          </ul>
          <Link to="/relationships" className="link">
            Open the relationships
          </Link>
        </section>
      )}

      {checks.length > 0 && <Results preview={shown.preview} />}
      {changed > 0 && <Reasons preview={shown.preview} types={shown.types} />}
      {!outdated && <Difference types={shown.types} before={before} version={version} />}

      {dialog && (
        <ActivateDialog
          preview={preview}
          source={source}
          onClose={() => {
            setDialog(false);
          }}
          onPreviewAgain={async () => {
            await onPreviewAgain();
            setDialog(false);
          }}
          onDone={(activated) => {
            setDone({ version: activated, preview, types });
            setDialog(false);
            // The draft has become a version. The checks are of use for the next one. Another tab may have a new draft.
            const draft = loadDraft(me.tenant);
            if (draft.source === source) saveDraft(me.tenant, { ...draft, source: null });
            refresh();
            setTimeout(() => heading.current?.focus());
          }}
        />
      )}
    </>
  );
}

function title({ checks, changed, misfits }: Preview, version: number): string {
  if (misfits.length > 0) return `Version ${version} does not fit the stored relationships`;
  if (checks.length === 0) return `Version ${version} was not tried yet`;
  return `Version ${version} changes ${changed === 0 ? 'none' : changed} of ${changed === 0 ? 'the ' : ''}${checks.length} sample checks`;
}

function subtitle({ checks, misfits, version: before }: Preview, version: number): string {
  if (misfits.length > 0) {
    return 'It cannot be activated and no check was run. Delete these relationships first, or change the draft.';
  }
  const fits = `All stored relationships fit version ${version}. `;
  const stays =
    before === 0
      ? 'There is no version in force yet.'
      : `Version ${before} stays active until you activate this one.`;
  return `${fits}${checks.length === 0 ? 'Without sample checks, nobody knows what it changes. ' : ''}${stays}`;
}

function doneText({ checks, changed }: Preview): string {
  const log = 'The change is in the audit log.';
  if (checks.length === 0) return log;
  return changed === 0
    ? `The ${checks.length} sample checks return the same results as before. ${log}`
    : `${changed} of ${checks.length} sample checks now return a different result. ${log}`;
}

function Misfit({ text }: { text: string }) {
  const end = text.indexOf(': ');
  return (
    <span className="anywhere">
      <span className="mono">
        <Fact text={text.slice(0, end)} />
      </span>
      <br />
      <span className="muted">{text.slice(end + 2)}</span>
    </span>
  );
}

/** A table if the checks fill one. Otherwise, and on a phone, only what changes, with the rest one click away. */
function Results({ preview: { checks, changed } }: { preview: Preview }) {
  const narrow = useNarrow();
  const [same, setSame] = useState(false);
  const grid = useMemo(() => toGrid(checks), [checks]);
  const unchanged = checks.length - changed;
  if (grid && !narrow) {
    return (
      <div className="panel table">
        <ResultGrid grid={grid} />
      </div>
    );
  }
  return (
    <section className="panel">
      <h2>{changed === 0 ? 'No result changes' : 'Results that change'}</h2>
      {changed > 0 && <ChangeList checks={checks} />}
      {unchanged > 0 && (
        <button
          type="button"
          className="link"
          aria-expanded={same}
          onClick={() => {
            setSame(!same);
          }}
        >
          {same ? 'Hide' : 'Show'} the {unchanged}{' '}
          {unchanged === 1 ? 'result that stays' : 'results that stay'} the same
        </button>
      )}
      {same && <SameList checks={checks} />}
    </section>
  );
}

function Reasons({ preview, types }: { preview: Preview; types: TypeChange[] }) {
  return (
    <section className="reasons" aria-labelledby="reasons-title">
      <h2 id="reasons-title" className="visually-hidden">
        Why results change
      </h2>
      {reasonsFor(preview.checks, types, preview.version).map((reason) => (
        <div key={reason.key}>
          <h3>
            <Mark kind={reason.mark} size={22} />
            <span className="anywhere">{reason.title}</span>
          </h3>
          <p>{reason.text}</p>
          <div className="mono">
            {reason.rules.map(({ name, pieces }) => (
              <p key={name}>
                {name} = <Pieces pieces={pieces} />
              </p>
            ))}
            {reason.relationships.map((relationship) => (
              <p key={relationship}>
                <Fact text={relationship} />
              </p>
            ))}
          </div>
        </div>
      ))}
    </section>
  );
}

function Difference({
  types,
  before,
  version,
}: {
  types: TypeChange[];
  before: number;
  version: number;
}): ReactNode {
  const narrow = useNarrow();
  const [full, setFull] = useState(!narrow);
  return (
    <section className="section">
      <div className="bar">
        <h2>{before === 0 ? `Schema, version ${version}` : `Schema, version ${before} to ${version}`}</h2>
        <button
          type="button"
          className="link"
          aria-expanded={full}
          onClick={() => {
            setFull(!full);
          }}
        >
          {full ? 'Hide the full schema' : 'Show the full schema'}
        </button>
      </div>
      <p className="muted difference-words">{changeWords(countChanges(types), version)}</p>
      {full && (
        <div className="panel">
          <Definitions types={types} />
        </div>
      )}
    </section>
  );
}
