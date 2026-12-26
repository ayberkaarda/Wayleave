import { screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { openConsole } from '../test/console';
import { problem, service } from '../test/service';

let sent: unknown[];

describe('relationships', () => {
  beforeEach(() => {
    sent = [];
    service.use(
      http.get('*/v1/relationships', () =>
        HttpResponse.json({
          items: [{ relationship: 'document:roadmap#editor@user:arlo', expiresAt: null }],
          nextCursor: null,
        }),
      ),
      http.post('*/v1/relationships/write', async ({ request }) => {
        sent.push(await request.json());
        return HttpResponse.json({ revision: 22, token: 'wt_22' });
      }),
    );
  });

  it('adds one after a confirmation, with its end in UTC', async () => {
    const user = await openConsole('/relationships');
    await user.click(await screen.findByRole('button', { name: 'Add a relationship' }));
    await user.type(screen.getByLabelText(/^Resource$/), 'document:roadmap');
    await user.selectOptions(screen.getByLabelText(/^Relation/, { selector: 'dialog select' }), 'viewer');
    await user.type(screen.getByLabelText(/^Subject$/), 'user:noor');
    await user.type(screen.getByLabelText(/^Ends at/), '2099-01-05T08:00');
    await user.click(screen.getByRole('button', { name: 'Continue' }));
    expect(sent).toEqual([]);
    await user.click(await screen.findByRole('button', { name: 'Add relationship' }));
    await expect
      .poll(() => sent)
      .toEqual([
        {
          changes: [
            {
              operation: 'CREATE',
              relationship: 'document:roadmap#viewer@user:noor',
              expiresAt: '2099-01-05T08:00:00.000Z',
            },
          ],
        },
      ]);
  });

  it('deletes after a confirmation', async () => {
    const user = await openConsole('/relationships');
    await user.click(await screen.findByRole('button', { name: /^Delete document:roadmap/ }));
    expect(sent).toEqual([]);
    await user.click(screen.getByRole('button', { name: 'Delete relationship' }));
    await expect
      .poll(() => sent)
      .toEqual([{ changes: [{ operation: 'DELETE', relationship: 'document:roadmap#editor@user:arlo' }] }]);
  });

  it('says that a refused change was not made', async () => {
    service.use(
      http.post('*/v1/relationships/write', () => problem(422, 'does_not_fit_schema', 'It does not fit.')),
    );
    const user = await openConsole('/relationships');
    await user.click(await screen.findByRole('button', { name: /^Delete document:roadmap/ }));
    await user.click(screen.getByRole('button', { name: 'Delete relationship' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/It does not fit/);
  });
});
