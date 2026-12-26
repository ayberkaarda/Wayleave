import { type ReactNode, useCallback, useEffect, useState } from 'react';
import { forgetKey, keptKey, KeyRefused, openSession, type Session } from '../auth/session';
import { SignIn } from '../auth/SignIn';
import type { Config } from '../config';
import { SignedIn } from './SignedIn';

const NO_LONGER = 'The service no longer accepts this key. It may have been revoked.';

/** Asks for a key first, and shows the console for as long as the service accepts it. */
export function App({ config }: { config: Config }): ReactNode {
  const [session, setSession] = useState<Session | null>(null);
  // A reload goes on with the key of this tab, so the form would only flash up.
  const [starting, setStarting] = useState(() => keptKey() !== null);
  const [notice, setNotice] = useState('');

  const leave = useCallback((reason: string) => {
    forgetKey();
    setSession(null);
    setNotice(reason);
  }, []);

  const enter = useCallback(
    (key: string) =>
      openSession(key, config.sampleKey, () => {
        leave(NO_LONGER);
      }),
    [config.sampleKey, leave],
  );

  useEffect(() => {
    const key = keptKey();
    if (key === null) return;
    enter(key)
      .then(setSession)
      .catch((error: unknown) => {
        if (error instanceof KeyRefused) leave(NO_LONGER);
        // The key stays, so a reload tries it again.
        else setNotice('The service did not answer. Reload the page to go on, or enter a key.');
      })
      .finally(() => {
        setStarting(false);
      });
  }, [enter, leave]);

  const open = async (key: string) => {
    const opened = await enter(key);
    setNotice('');
    setSession(opened);
  };

  if (session) {
    return (
      <SignedIn
        session={session}
        signOut={() => {
          leave('');
        }}
      />
    );
  }
  return starting ? null : <SignIn open={open} sampleKey={config.sampleKey} notice={notice} />;
}
