import { screen, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { openConsole } from '../test/console';
import { problem, service } from '../test/service';

describe('keys', () => {
  it('shows a secret once, and only the button closes that', async () => {
    let sent: unknown;
    service.use(
      http.post('*/v1/keys', async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json(
          { id: 'key_NEW', name: 'Reports', role: 'READER', secret: 'wl_SECRET' },
          { status: 201 },
        );
      }),
    );
    const user = await openConsole('/keys');
    await user.click(await screen.findByRole('button', { name: 'Create a key' }));
    await user.type(screen.getByLabelText(/^Name/), 'Reports');
    await user.click(screen.getByRole('button', { name: 'Continue' }));
    expect(sent).toBeUndefined();
    await user.click(screen.getByRole('button', { name: 'Create key' }));
    expect(await screen.findByText('wl_SECRET')).toBeInTheDocument();
    expect(sent).toEqual({ name: 'Reports', role: 'READER' });
    await user.keyboard('{Escape}');
    expect(screen.getByText('wl_SECRET')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'I have stored it' }));
    expect(screen.queryByText('wl_SECRET')).not.toBeInTheDocument();
  });

  it('revokes after a confirmation', async () => {
    let revoked = '';
    service.use(
      http.delete('*/v1/keys/:id', ({ params }) => {
        revoked = params['id'] as string;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const user = await openConsole('/keys');
    await user.click(await screen.findByRole('button', { name: 'Revoke Docs app' }));
    expect(revoked).toBe('');
    await user.click(screen.getByRole('button', { name: 'Revoke key' }));
    await expect.poll(() => revoked).toBe('key_DOCS');
  });

  it('warns about the own key and passes on a refusal', async () => {
    service.use(
      http.delete('*/v1/keys/:id', () =>
        problem(409, 'last_admin_key', 'This is the last admin key of the tenant.'),
      ),
    );
    const user = await openConsole('/keys');
    await user.click(await screen.findByRole('button', { name: 'Revoke first key' }));
    const dialog = within(screen.getByRole('dialog'));
    expect(dialog.getByText(/you will be signed out/)).toBeInTheDocument();
    await user.click(dialog.getByRole('button', { name: 'Revoke key' }));
    expect(await dialog.findByRole('alert')).toHaveTextContent('Not revoked. This is the last admin key');
  });

  it('takes a key that is gone already as revoked', async () => {
    service.use(http.delete('*/v1/keys/:id', () => problem(404, 'not_found', 'There is no such key.')));
    const user = await openConsole('/keys');
    await user.click(await screen.findByRole('button', { name: 'Revoke Docs app' }));
    await user.click(screen.getByRole('button', { name: 'Revoke key' }));
    await expect.poll(() => screen.queryByRole('dialog')).toBeNull();
  });
});
