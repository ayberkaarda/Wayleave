import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import type { Schemas } from '../api/client';
import type { Role } from '../auth/session';
import { allowed } from './explanations';

export const KEY = 'test-key';

/** Version 3 of the sample schema. */
export const SOURCE = `type user {}
type group {
  relation member: user | group#member
}
type folder {
  relation parent: folder
  relation owner: user
  relation viewer: user | group#member
  relation blocked: user | group#member
  permission view = viewer + owner + parent->view
  permission edit = (owner + parent->edit) - blocked
}
type document {
  relation parent: folder
  relation owner: user
  relation editor: user | group#member
  relation viewer: user | group#member
  relation blocked: user | group#member
  permission edit = (editor + owner) - blocked
  permission view = (viewer + editor + owner + parent->view) - blocked
}
`;

export const schema: Schemas['SchemaView'] = {
  version: 3,
  source: SOURCE,
  revision: 19,
  createdAt: '2026-01-05T08:00:00Z',
  token: 'wt_3',
};

export const problem = (status: number, code: string, detail: string, more: object = {}) =>
  HttpResponse.json(
    { title: 'Refused', status, code, detail, ...more },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );

export const me = (role: Role): Schemas['Me'] => ({
  tenant: 'lantern',
  keyId: 'key_ME',
  keyName: 'first key',
  role,
});

export const asRole = (role: Role) => http.get('*/v1/me', () => HttpResponse.json(me(role)));

const empty = () => HttpResponse.json({ items: [], nextCursor: null, revision: 21, token: 'wt_21' });

/** A tenant with the sample schema and hardly any data. A test replaces what it is about. */
export const service = setupServer(
  http.get('*/config.json', () => HttpResponse.json({ sampleKey: '' })),
  http.get('*/v1/me', ({ request }) =>
    request.headers.get('Authorization') === `Bearer ${KEY}`
      ? HttpResponse.json(me('ADMIN'))
      : problem(401, 'unauthenticated', 'A valid key is needed.'),
  ),
  http.get('*/v1/schema', () => HttpResponse.json(schema)),
  http.get('*/v1/schema/versions', () =>
    HttpResponse.json({ items: [{ ...schema, createdBy: 'key_ME' }], nextCursor: null }),
  ),
  http.get('*/v1/relationships', empty),
  http.get('*/v1/audit', empty),
  http.get('*/v1/keys', () =>
    HttpResponse.json({
      items: [
        { id: 'key_ME', name: 'first key', role: 'ADMIN', createdAt: '2026-01-05T08:00:00Z' },
        { id: 'key_DOCS', name: 'Docs app', role: 'WRITER', createdAt: '2026-01-05T08:00:00Z' },
      ],
    }),
  ),
  http.post('*/v1/list-subjects', empty),
  http.post('*/v1/check', () =>
    HttpResponse.json({ allowed: true, revision: 21, token: 'wt_21', explanation: allowed }),
  ),
);
