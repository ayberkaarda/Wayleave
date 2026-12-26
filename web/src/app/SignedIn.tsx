import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { createBrowserRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { Refused } from '../api/client';
import type { Session } from '../auth/session';
import { createWatch } from '../watch/stream';
import { type Console, ConsoleContext } from './console';
import { routes } from './routes';

const createQueries = () =>
  new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 5_000,
        // A refusal does not change by asking again.
        retry: (failures, error) => !(error instanceof Refused) && failures < 2,
        retryDelay: 600,
      },
    },
  });

/** Everything that belongs to one key. It is gone when the key is, so nothing of it can be seen with the next one. */
export function SignedIn({ session, signOut }: { session: Session; signOut: () => void }) {
  const [queries] = useState(createQueries);
  const [router] = useState(() => createBrowserRouter(routes));
  const [watch] = useState(() => createWatch(session.listen));
  const [lastWrite, setLastWrite] = useState<Console['lastWrite']>(null);

  useEffect(
    () => () => {
      watch.stop();
      router.dispose();
    },
    [router, watch],
  );

  const value = useMemo(
    () => ({ ...session, signOut, watch, lastWrite, setLastWrite }),
    [session, signOut, watch, lastWrite],
  );
  return (
    <ConsoleContext value={value}>
      <QueryClientProvider client={queries}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </ConsoleContext>
  );
}
