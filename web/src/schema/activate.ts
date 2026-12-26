import { answer, AnswerLost, type Api, Refused } from '../api/client';

export type Activation =
  | { name: 'done'; version: number }
  /** Another version is in force than the one that the preview compared with. */
  | { name: 'changed'; reason: string }
  | { name: 'refused'; reason: string }
  /** No answer arrived. `inForce` is what the service said afterwards, or null if it said nothing either. */
  | { name: 'unknown'; inForce: number | null };

/**
 * Puts a schema in force, but only in the place of the version that it was compared with. That makes trying again safe:
 * if an earlier request did arrive, the next one is refused and not carried out twice.
 */
export async function activate(api: Api, source: string, expectedVersion: number): Promise<Activation> {
  try {
    const { version } = await answer(api.PUT('/v1/schema', { body: { source, expectedVersion } }));
    return { name: 'done', version };
  } catch (error) {
    const lost = error instanceof AnswerLost;
    if (!lost && !(error instanceof Refused)) throw error;
    if (!lost && error.code !== 'schema_changed') return { name: 'refused', reason: error.message };
    const now = await answer(api.GET('/v1/schema')).catch(() => null);
    if (now?.version === expectedVersion + 1 && now.source === source)
      return { name: 'done', version: now.version };
    return lost
      ? { name: 'unknown', inForce: now?.version ?? null }
      : { name: 'changed', reason: error.message };
  }
}
