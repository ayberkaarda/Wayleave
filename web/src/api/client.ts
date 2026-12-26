import createClient, { type Client } from 'openapi-fetch';
import type { components, paths } from './schema';

export type Schemas = components['schemas'];
export type Api = Client<paths>;

/** A mistake in the text of a schema. Lines and columns start at 1. */
export type SchemaMistake = NonNullable<Schemas['Problem']['problems']>[number];

/** The service refused the request, so nothing was changed. `code` is stable, `message` is for people. */
export class Refused extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    detail: string,
    readonly mistakes: SchemaMistake[] = [],
  ) {
    super(detail);
  }
}

/** Nobody knows whether the request was carried out: no answer arrived, or the server failed on the way. */
export class AnswerLost extends Error {
  constructor() {
    super('The service did not answer.');
  }
}

/** Sends every request with the key. `onKeyRefused` is called when the service does not accept it any more. */
export function createApi(key: string, onKeyRefused: () => void, send: typeof fetch = fetch): Api {
  const api = createClient<paths>({
    baseUrl: window.location.origin,
    // For a connection that died without a word. The service itself gives up earlier.
    fetch: (request) => send(request, { signal: AbortSignal.timeout(40_000) }),
  });
  api.use({
    onRequest({ request }) {
      request.headers.set('Authorization', `Bearer ${key}`);
      return request;
    },
    onResponse({ response }) {
      if (response.status === 401) onKeyRefused();
    },
  });
  return api;
}

/** Opens the stream of changes after a token, or from now on without one. It has no time limit. */
export type Listen = (after: string | null, signal: AbortSignal) => Promise<Response>;

export function createListen(key: string, onKeyRefused: () => void): Listen {
  return async (after, signal) => {
    const query = after === null ? '' : `?after=${encodeURIComponent(after)}`;
    // Not an EventSource, because that cannot send a key.
    const response = await fetch(`/v1/watch${query}`, {
      headers: { Authorization: `Bearer ${key}`, Accept: 'text/event-stream' },
      signal,
    });
    if (response.status === 401) onKeyRefused();
    return response;
  };
}

interface Result<T> {
  data?: T;
  error?: unknown;
  response: Response;
}

/** Waits for an answer, or throws {@link Refused} or {@link AnswerLost}. */
export async function answer<T>(call: Promise<Result<T>>): Promise<T> {
  let result: Result<T>;
  try {
    result = await call;
  } catch (error) {
    // fetch reports every network problem as a TypeError, and a body that is cut off as a SyntaxError.
    if (error instanceof TypeError || error instanceof SyntaxError || error instanceof DOMException) {
      throw new AnswerLost();
    }
    throw error;
  }
  const { response, data, error } = result;
  if (response.ok) return data as T;
  // 408: something on the way stopped waiting.
  if (response.status >= 500 || response.status === 408) throw new AnswerLost();
  throw refusal(response.status, error);
}

export function refusal(status: number, body: unknown): Refused {
  const problem = (typeof body === 'object' && body !== null ? body : {}) as Partial<Schemas['Problem']>;
  const detail = problem.detail ?? `The request was refused (${status}).`;
  const fields = (problem.violations ?? []).map(({ field, message }) => `${field}: ${message}.`);
  return new Refused(
    status,
    problem.code ?? 'unknown',
    [detail, ...fields].join(' '),
    problem.problems ?? [],
  );
}
