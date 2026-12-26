import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { type Api, createApi } from '../api/client';
import { problem, schema, service } from '../test/service';
import { activate } from './activate';

const put = (reply: () => Response) => {
  service.use(http.put('*/v1/schema', reply));
};
const inForce = (version: number, source: string) => {
  service.use(http.get('*/v1/schema', () => HttpResponse.json({ ...schema, version, source })));
};

describe('activating a schema', () => {
  let api: Api;
  beforeEach(() => {
    api = createApi('test-key', () => undefined);
  });

  it('names the version that the preview compared with', async () => {
    let sent: unknown;
    service.use(
      http.put('*/v1/schema', async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json({ ...schema, version: 4 });
      }),
    );
    expect(await activate(api, 'type user {}', 3)).toEqual({ name: 'done', version: 4 });
    expect(sent).toEqual({ source: 'type user {}', expectedVersion: 3 });
  });

  it('tells that somebody else was faster', async () => {
    put(() => problem(409, 'schema_changed', 'Version 4 is in force and not version 3.'));
    inForce(4, 'type other {}');
    expect(await activate(api, 'type user {}', 3)).toEqual({
      name: 'changed',
      reason: 'Version 4 is in force and not version 3.',
    });
  });

  it('passes on why the service refuses', async () => {
    put(() => problem(409, 'schema_in_use', 'Relationships use document#viewer.'));
    expect(await activate(api, 'type user {}', 3)).toEqual({
      name: 'refused',
      reason: 'Relationships use document#viewer.',
    });
  });

  it('looks whether it worked if the answer was lost', async () => {
    put(() => HttpResponse.error());
    inForce(4, 'type user {}');
    expect(await activate(api, 'type user {}', 3)).toEqual({ name: 'done', version: 4 });
  });

  it('does not take the version of somebody else for its own', async () => {
    put(() => HttpResponse.error());
    inForce(4, 'type other {}');
    expect(await activate(api, 'type user {}', 3)).toEqual({ name: 'unknown', inForce: 4 });
  });

  it('admits that nobody knows if the service stays silent', async () => {
    put(() => HttpResponse.error());
    service.use(http.get('*/v1/schema', () => HttpResponse.error()));
    expect(await activate(api, 'type user {}', 3)).toEqual({ name: 'unknown', inForce: null });
  });
});
