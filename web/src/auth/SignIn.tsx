import { type SyntheticEvent, useState } from 'react';
import { AnswerLost } from '../api/client';
import { Field } from '../ui/Field';
import { Logo } from '../ui/Logo';
import { Notice } from '../ui/Notice';
import { KeyRefused } from './session';
import './SignIn.css';

interface Props {
  open: (key: string) => Promise<void>;
  /** The key of the tenant with sample data, or empty if this server has none. */
  sampleKey: string;
  /** Why somebody is here again. */
  notice: string;
}

export function SignIn({ open, sampleKey, notice }: Props) {
  const [key, setKey] = useState('');
  const [busy, setBusy] = useState<'key' | 'sample' | null>(null);
  const [problem, setProblem] = useState('');

  const enter = async (with_: 'key' | 'sample') => {
    setBusy(with_);
    setProblem('');
    try {
      await open(with_ === 'sample' ? sampleKey : key);
    } catch (error) {
      setBusy(null);
      setProblem(
        error instanceof KeyRefused
          ? error.message
          : error instanceof AnswerLost
            ? 'The service did not answer. Try again in a moment.'
            : 'The console could not be opened. Try again in a moment.',
      );
      document.getElementById('key')?.focus();
    }
  };

  return (
    <div className="sign-in">
      <header className="sign-in-land">
        <div className="sign-in-logo">
          <Logo />
          <span className="visually-hidden">Wayleave</span>
        </div>
        <p className="sign-in-line">Allowed, because there is a path.</p>
        <Land />
      </header>
      <main className="sign-in-form">
        <form
          onSubmit={(event: SyntheticEvent) => {
            event.preventDefault();
            if (key.trim() === '') {
              setProblem('Enter a key.');
              document.getElementById('key')?.focus();
            } else void enter('key');
          }}
          noValidate
        >
          <h1>Open the console</h1>
          <p className="lead">Enter an API key of your tenant. The console can do what the key can do.</p>
          <Field id="key" label="API key" hint="It stays in this tab and is forgotten when you close it.">
            <input
              id="key"
              type="password"
              className="input"
              value={key}
              aria-invalid={problem !== ''}
              aria-describedby="key-hint"
              autoCapitalize="none"
              autoComplete="off"
              spellCheck={false}
              onChange={(event) => {
                setKey(event.target.value);
              }}
            />
          </Field>
          <button type="submit" className="button primary" disabled={busy !== null}>
            {busy === 'key' ? 'Opening' : 'Open'}
          </button>
          <div className="sign-in-problem">
            {(problem || notice) && busy === null && <Notice>{problem || notice}</Notice>}
          </div>
        </form>
        {sampleKey !== '' && (
          <section className="sign-in-sample">
            <h2>No key at hand?</h2>
            <p>This server has a tenant with sample data that everybody can change.</p>
            <button
              type="button"
              className="button"
              disabled={busy !== null}
              onClick={() => void enter('sample')}
            >
              {busy === 'sample' ? 'Opening' : 'Open the sample tenant'}
            </button>
          </section>
        )}
      </main>
    </div>
  );
}

/** Four plots and the lane of the symbol that crosses them, level or on its 3:8 slope. */
function Land() {
  return (
    <svg className="land" viewBox="0 0 720 300" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
      <path fill="var(--forest)" d="M0 0H190V300H0Z" />
      <path fill="var(--fern)" d="M190 0H360V300H190Z" />
      <path fill="var(--forest)" d="M360 0H550V300H360Z" />
      <path fill="var(--fern)" d="M550 0H720V300H550Z" />
      <path fill="var(--mint)" d="M0 168H232L262 88H458L488 168H720V204H463L433 124H287L257 204H0Z" />
    </svg>
  );
}
