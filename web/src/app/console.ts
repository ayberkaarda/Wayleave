import { createContext, useContext, useEffect } from 'react';
import type { Session } from '../auth/session';
import type { Watch } from '../watch/stream';

/** What every page needs. */
export interface Console extends Session {
  signOut: () => void;
  watch: Watch;
  /** The state after the latest write from here. A check can ask for one that is not older. */
  lastWrite: { token: string; revision: number } | null;
  setLastWrite: (write: { token: string; revision: number }) => void;
}

export const ConsoleContext = createContext<Console | null>(null);

export function useConsole(): Console {
  const console = useContext(ConsoleContext);
  if (!console) throw new Error('This component needs a ConsoleContext.');
  return console;
}

export function useTitle(title: string) {
  useEffect(() => {
    document.title = `${title} · Wayleave`;
  }, [title]);
}
