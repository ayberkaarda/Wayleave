import { answer, type Api, createApi, createListen, type Listen, Refused, type Schemas } from '../api/client';

export type Role = Schemas['Me']['role'];

const ROLES: Role[] = ['READER', 'WRITER', 'ADMIN'];
const PLACE = 'wayleave.key';

/** An open console: what the key may do, and the way to the service with it. */
export interface Session {
  me: Schemas['Me'];
  api: Api;
  listen: Listen;
  /** Whether this is the tenant with sample data. */
  sample: boolean;
  /** Each role includes the ones before it. */
  can: (role: Role) => boolean;
}

/**
 * The key lives in this tab and is never a part of an address. A browser copies it if somebody duplicates the tab, and
 * may bring it back together with the tab (docs/adr/0016).
 */
export const keptKey = () => sessionStorage.getItem(PLACE);
export const forgetKey = () => {
  sessionStorage.removeItem(PLACE);
};

/** The reason why a key does not open the console, in words for the person who entered it. */
export class KeyRefused extends Error {}

export async function openSession(
  entered: string,
  sampleKey: string,
  onKeyRefused: () => void,
): Promise<Session> {
  const key = entered.trim();
  // A header cannot carry anything else, so this can never be a key.
  if (!/^[\x21-\x7e]+$/.test(key)) throw new KeyRefused('This is not a key. Keys have no spaces.');
  let opened = false;
  const refused = () => {
    // A late answer to an earlier key must not end the session of the next one.
    if (opened && keptKey() === key) onKeyRefused();
  };
  const api = createApi(key, refused);
  const me = await answer(api.GET('/v1/me')).catch((error: unknown) => {
    if (error instanceof Refused && error.status === 401) {
      throw new KeyRefused('The service does not accept this key. It may have been revoked.');
    }
    throw error;
  });
  opened = true;
  sessionStorage.setItem(PLACE, key);
  return {
    me,
    api,
    listen: createListen(key, refused),
    sample: key === sampleKey,
    can: (role) => ROLES.indexOf(role) <= ROLES.indexOf(me.role),
  };
}
