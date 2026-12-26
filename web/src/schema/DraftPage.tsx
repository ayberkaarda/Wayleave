import { type SyntheticEvent, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { Refused, type SchemaMistake } from '../api/client';
import { useSchema } from '../api/queries';
import { useConsole, useTitle } from '../app/console';
import { count } from '../checks/words';
import { Failed, reason } from '../ui/Failed';
import { Field } from '../ui/Field';
import { Notice } from '../ui/Notice';
import { loadDraft, MOST_SAMPLES, readSamples, saveDraft, writeSamples } from './draft';
import { useNewPreview } from './usePreview';
import './DraftPage.css';

/** The text of a new version and the checks to try it with. */
export function DraftPage() {
  const { data: schema, error, isPending, refetch } = useSchema();
  useTitle('Draft of a schema');
  if (error) return <Failed error={error} what="The schema" retry={refetch} />;
  if (isPending) return <h1>Draft a new version</h1>;
  return <Editor inForce={schema} />;
}

function Editor({ inForce }: { inForce: { version: number; source: string } | null }) {
  const { me } = useConsole();
  const [kept] = useState(() => loadDraft(me.tenant));
  const [source, setSource] = useState(kept.source ?? inForce?.source ?? 'type user {}\n');
  const [checks, setChecks] = useState(() => writeSamples(kept.samples));
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<{ text: string; mistakes: SchemaMistake[] } | null>(null);
  const editor = useRef<HTMLTextAreaElement>(null);
  const navigate = useNavigate();
  const preview = useNewPreview();
  const read = readSamples(checks);
  const version = (inForce?.version ?? 0) + 1;

  const keep = (text: string, lines: string) => {
    const { samples, mistake } = readSamples(lines);
    // Half a line is not a check yet, so the last complete list stays.
    saveDraft(me.tenant, { source: text, samples: mistake === '' ? samples : loadDraft(me.tenant).samples });
  };

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    if (read.mistake !== '') {
      document.getElementById('draft-checks')?.focus();
      return;
    }
    keep(source, checks);
    setBusy(true);
    setProblem(null);
    try {
      await preview(source, read.samples);
      await navigate('/schema/preview');
    } catch (error) {
      setProblem({
        text: reason(error),
        mistakes: error instanceof Refused ? error.mistakes : [],
      });
      editor.current?.focus();
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={(event) => void submit(event)} noValidate>
      <div className="head">
        <div>
          <h1>Draft of version {version}</h1>
          <p className="lead">
            Nothing here is in force. The draft stays in this browser until you preview and activate it.
          </p>
        </div>
        <div className="head-actions">
          <Link to="/schema" className="button">
            Close
          </Link>
          <button type="submit" className="button primary" disabled={busy}>
            {busy ? 'Comparing' : 'Preview the changes'}
          </button>
        </div>
      </div>

      {problem && (
        <div className="draft-problem">
          <Notice>
            <b>The draft was not compared.</b> {problem.text}
            {problem.mistakes.length > 0 && (
              <ul>
                {problem.mistakes.map(({ line, column, message }) => (
                  <li key={`${line} ${column} ${message}`}>
                    <button
                      type="button"
                      className="link"
                      onClick={() => {
                        select(editor.current, line);
                      }}
                    >
                      Line {line}
                    </button>{' '}
                    {message}
                  </li>
                ))}
              </ul>
            )}
          </Notice>
        </div>
      )}

      <div className="draft">
        <Field
          id="draft-source"
          label="Schema"
          hint={
            inForce &&
            source !== inForce.source && (
              <button
                type="button"
                className="link"
                onClick={() => {
                  setSource(inForce.source);
                  keep(inForce.source, checks);
                }}
              >
                Start again from version {inForce.version}
              </button>
            )
          }
        >
          <textarea
            ref={editor}
            id="draft-source"
            className="input mono"
            rows={26}
            value={source}
            aria-invalid={(problem?.mistakes.length ?? 0) > 0}
            autoCapitalize="none"
            autoComplete="off"
            spellCheck={false}
            onChange={(event) => {
              setSource(event.target.value);
              keep(event.target.value, checks);
            }}
          />
        </Field>
        <Field
          id="draft-checks"
          label="Sample checks, one in each line"
          wrong={read.mistake !== ''}
          hint={
            read.mistake ||
            `${count(read.samples.length, 'check')} of at most ${MOST_SAMPLES}. Choose the ones that matter to you: the preview says nothing about others.`
          }
        >
          <textarea
            id="draft-checks"
            className="input mono"
            rows={26}
            value={checks}
            placeholder={'user:mira view document:roadmap\nuser:mira edit document:roadmap'}
            aria-invalid={read.mistake !== ''}
            aria-describedby="draft-checks-hint"
            autoCapitalize="none"
            autoComplete="off"
            spellCheck={false}
            onChange={(event) => {
              setChecks(event.target.value);
              keep(source, event.target.value);
            }}
          />
        </Field>
      </div>
    </form>
  );
}

function select(editor: HTMLTextAreaElement | null, line: number) {
  if (!editor) return;
  const lines = editor.value.split('\n');
  const start = lines.slice(0, line - 1).reduce((sum, text) => sum + text.length + 1, 0);
  editor.focus();
  editor.setSelectionRange(start, start + (lines[line - 1]?.length ?? 0));
}
