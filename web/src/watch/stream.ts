import { type Listen, refusal } from '../api/client';
import { createParser, type ServerEvent } from './sse';

export interface Change {
  operation: 'CREATED' | 'DELETED';
  relationship: string;
  expiresAt: string | null;
}

/** Everything that one write did. */
export interface Write {
  revision: number;
  token: string;
  at: string;
  schemaVersion: number | null;
  changes: Change[];
}

export type Status =
  | { name: 'connecting' }
  | { name: 'live' }
  /** Nobody listens until `retryAt`. The next try goes on from the last token, if there was one. */
  | { name: 'lost'; reason: string; retryAt: number }
  | { name: 'paused' }
  /** Trying again does not help. If `gap`, what happened since the last event cannot be had any more. */
  | { name: 'ended'; reason: string; gap: boolean };

export interface WatchState {
  status: Status;
  /** Newest first. */
  writes: Write[];
  /** How many writes were dropped from the end of the list. */
  dropped: number;
  /** The last revision up to which everything was received, or null before the first answer. */
  revision: number | null;
}

/** Follows the changes of the tenant. It remembers where it was, so it can stop and go on without missing any. */
export interface Watch {
  subscribe: (changed: () => void) => () => void;
  state: () => WatchState;
  /** Goes on, unless somebody paused it. */
  start: () => void;
  stop: () => void;
  pause: () => void;
  resume: () => void;
  /** Forgets the position and the writes before the gap, and listens from now on. */
  restart: () => void;
}

const KEPT = 200;
/** The service sends a sign of life every 15 seconds. */
const SILENCE = 40_000;
const LONGEST_WAIT = 15_000;

export function createWatch(listen: Listen): Watch {
  let state: WatchState = { status: { name: 'connecting' }, writes: [], dropped: 0, revision: null };
  let token: string | null = null;
  let running: AbortController | null = null;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let failures = 0;
  const listeners = new Set<() => void>();

  const set = (change: Partial<WatchState>) => {
    state = { ...state, ...change };
    listeners.forEach((changed) => {
      changed();
    });
  };

  const take = ({ name, id, data }: ServerEvent) => {
    if (name === 'position') {
      const { revision } = JSON.parse(data) as { revision: number };
      set({ status: { name: 'live' }, revision });
    } else if (name === 'write') {
      const write = JSON.parse(data) as Write;
      // The service delivers at least once: after a break, the last event can come again.
      if (state.revision !== null && write.revision <= state.revision) return;
      const writes = [write, ...state.writes];
      set({
        status: { name: 'live' },
        revision: write.revision,
        writes: writes.slice(0, KEPT),
        dropped: state.dropped + Math.max(writes.length - KEPT, 0),
      });
    } else return;
    failures = 0;
    if (id !== null) token = id;
  };

  const connect = async (mine: AbortController) => {
    set({ status: { name: 'connecting' } });
    let silence: ReturnType<typeof setTimeout> | undefined;
    const alive = () => {
      clearTimeout(silence);
      silence = setTimeout(() => {
        if (mine === running) lost('Nothing arrived for a while.');
      }, SILENCE);
    };
    try {
      alive();
      const response = await listen(token, mine.signal);
      if (mine !== running) return;
      if (!response.ok || !response.body) {
        const refused = refusal(response.status, await response.json().catch(() => null));
        if (mine !== running) return;
        // Too many streams, or a server that is about to come back: both can be over in a moment.
        if (response.status === 429 || response.status >= 500) lost(refused.message);
        else end(refused.message, response.status === 410 || refused.code === 'invalid_token');
        return;
      }
      const parse = createParser();
      const decoder = new TextDecoder();
      const reader = response.body.getReader();
      for (;;) {
        const { done, value } = await reader.read();
        if (mine !== running) return;
        if (done) break;
        alive();
        parse(decoder.decode(value, { stream: true })).forEach(take);
      }
      lost('The service ended the connection.');
    } catch {
      if (mine === running) lost('The connection broke.');
    } finally {
      clearTimeout(silence);
    }
  };

  const begin = () => {
    halt();
    running = new AbortController();
    void connect(running);
  };

  const halt = () => {
    clearTimeout(timer);
    const mine = running;
    running = null;
    mine?.abort();
  };

  const lost = (reason: string) => {
    halt();
    const wait = Math.min(1_000 * 2 ** failures, LONGEST_WAIT);
    failures++;
    set({ status: { name: 'lost', reason, retryAt: Date.now() + wait } });
    timer = setTimeout(begin, wait);
  };

  const end = (reason: string, gap: boolean) => {
    halt();
    set({ status: { name: 'ended', reason, gap } });
  };

  return {
    subscribe(changed) {
      listeners.add(changed);
      return () => listeners.delete(changed);
    },
    state: () => state,
    start() {
      if (running || state.status.name === 'paused' || state.status.name === 'ended') return;
      failures = 0;
      begin();
    },
    stop: halt,
    pause() {
      halt();
      set({ status: { name: 'paused' } });
    },
    resume() {
      failures = 0;
      begin();
    },
    restart() {
      token = null;
      failures = 0;
      set({ revision: null, writes: [], dropped: 0 });
      begin();
    },
  };
}
