import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Listen } from '../api/client';
import { createWatch } from './stream';

interface Connection {
  after: string | null;
  signal: AbortSignal;
  send: (text: string) => void;
  end: () => void;
}

/** A service that keeps every connection open until the test ends it. */
function listener(refuse: (() => Response | null) | null = null) {
  const connections: Connection[] = [];
  const listen: Listen = (after, signal) => {
    const refused = refuse?.();
    if (refused) return Promise.resolve(refused);
    return new Promise((resolve) => {
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          connections.push({
            after,
            signal,
            send: (text) => {
              controller.enqueue(new TextEncoder().encode(text));
            },
            end: () => {
              controller.close();
            },
          });
        },
      });
      resolve(new Response(body));
    });
  };
  return { listen, connections };
}

const position = (revision: number) =>
  `event:position\nid:t${revision}\ndata:{"revision":${revision},"token":"t${revision}"}\n\n`;
const write = (revision: number) =>
  `event:write\nid:t${revision}\ndata:${JSON.stringify({ revision, token: `t${revision}`, at: '2026-01-05T08:00:00Z', schemaVersion: null, changes: [] })}\n\n`;
const settle = () => vi.advanceTimersByTimeAsync(0);
const refusal = (status: number, code: string) =>
  new Response(JSON.stringify({ code, detail: 'No.' }), { status });

describe('the watch', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('is live only after the service has said something', async () => {
    const { listen, connections } = listener();
    const watch = createWatch(listen);
    watch.start();
    await settle();
    expect(watch.state().status.name).toBe('connecting');
    connections[0]?.send(position(5));
    await settle();
    expect(watch.state()).toMatchObject({ status: { name: 'live' }, revision: 5 });
    watch.stop();
  });

  it('goes on after the last token and drops what comes twice', async () => {
    const { listen, connections } = listener();
    const watch = createWatch(listen);
    watch.start();
    await settle();
    connections[0]?.send(position(5) + write(6) + write(7));
    await settle();
    connections[0]?.end();
    await settle();
    expect(watch.state().status.name).toBe('lost');

    await vi.advanceTimersByTimeAsync(1_000);
    expect(connections[1]?.after).toBe('t7');
    connections[1]?.send(position(7) + write(7) + write(8));
    await settle();
    expect(watch.state().writes.map(({ revision }) => revision)).toEqual([8, 7, 6]);
    watch.stop();
  });

  it('takes a silent connection for a lost one', async () => {
    const { listen, connections } = listener();
    const watch = createWatch(listen);
    watch.start();
    await settle();
    connections[0]?.send(position(5));
    await vi.advanceTimersByTimeAsync(40_000);
    expect(watch.state().status.name).toBe('lost');
    expect(connections[0]?.signal.aborted).toBe(true);
    watch.stop();
  });

  it('waits longer after each failure', async () => {
    let tries = 0;
    const { listen } = listener(() => {
      tries++;
      return refusal(503, 'busy');
    });
    const watch = createWatch(listen);
    watch.start();
    await vi.advanceTimersByTimeAsync(7_000);
    expect(tries).toBe(4);
    watch.stop();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(tries).toBe(4);
  });

  it('does not connect while it is paused, and goes on where it was', async () => {
    const { listen, connections } = listener();
    const watch = createWatch(listen);
    watch.start();
    await settle();
    connections[0]?.send(position(5));
    await settle();
    watch.pause();
    await vi.advanceTimersByTimeAsync(60_000);
    watch.start();
    expect(connections).toHaveLength(1);
    expect(watch.state().status.name).toBe('paused');
    watch.resume();
    await settle();
    expect(connections[1]?.after).toBe('t5');
    watch.stop();
  });

  it('stops and admits a gap if its position is too old', async () => {
    let old = true;
    const { listen, connections } = listener(() => (old ? refusal(410, 'position_expired') : null));
    const watch = createWatch(listen);
    watch.start();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(watch.state().status).toEqual({ name: 'ended', reason: 'No.', gap: true });
    old = false;
    watch.restart();
    await settle();
    expect(connections[0]?.after).toBeNull();
    // Later writes must not look like they follow the ones before the gap.
    expect(watch.state().writes).toEqual([]);
    watch.stop();
  });

  it('keeps the latest 200 writes and counts the others', async () => {
    const { listen, connections } = listener();
    const watch = createWatch(listen);
    watch.start();
    await settle();
    connections[0]?.send(Array.from({ length: 203 }, (_, index) => write(index + 1)).join(''));
    await settle();
    expect(watch.state().writes).toHaveLength(200);
    expect(watch.state().dropped).toBe(3);
    watch.stop();
  });
});
