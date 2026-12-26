import { screen, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { openConsole } from '../test/console';
import { blockedHere } from '../test/explanations';
import { problem, service } from '../test/service';

const QUESTION = '/check?subject=user%3Amira&permission=view&resource=document%3Aroadmap';

describe('a check', () => {
  it('shows the answer, the way and the state that it is about', async () => {
    await openConsole(QUESTION);
    expect(await screen.findByRole('heading', { name: 'Allowed' })).toBeInTheDocument();
    const path = within(await screen.findByRole('region', { name: 'Path' }));
    for (const name of ['mira', 'eng', 'company', 'launch']) expect(path.getByText(name)).toBeInTheDocument();
    expect(screen.getByText(/Read at revision/)).toHaveTextContent('21');
  });

  it('asks with the question and the consistency of the form', async () => {
    const asked: unknown[] = [];
    service.use(
      http.post('*/v1/check', async ({ request }) => {
        asked.push(await request.json());
        return HttpResponse.json({
          allowed: false,
          revision: 21,
          token: 'wt_21',
          explanation: blockedHere,
        });
      }),
    );
    const user = await openConsole('/check');
    await user.type(await screen.findByLabelText('Can this subject'), 'user:teo');
    await user.type(screen.getByLabelText('to this resource'), 'document:roadmap');
    await user.selectOptions(screen.getByLabelText('do this'), 'view');
    await user.click(screen.getByRole('button', { name: 'Check' }));
    expect(await screen.findByRole('heading', { name: 'Denied' })).toBeInTheDocument();
    expect(asked[0]).toMatchObject({
      subject: 'user:teo',
      permission: 'view',
      resource: 'document:roadmap',
      consistency: { mode: 'FULL' },
    });
  });

  it('shows a limit as an error, without a way', async () => {
    service.use(
      http.post('*/v1/check', () =>
        problem(422, 'limit_exceeded', 'This needs more than 25 relationships in a row.'),
      ),
    );
    await openConsole(QUESTION);
    expect(await screen.findByRole('heading', { name: 'No answer' })).toBeInTheDocument();
    expect(screen.queryByText('Allowed')).not.toBeInTheDocument();
    expect(screen.queryByText('Denied')).not.toBeInTheDocument();
    expect(await screen.findByText('not known')).toBeInTheDocument();
  });

  it('does not ask for a list that cannot exist', async () => {
    service.use(
      http.post('*/v1/check', () => problem(422, 'not_in_schema', 'The schema has no type planet.')),
      http.post('*/v1/list-subjects', () => {
        throw new Error('Not needed');
      }),
    );
    await openConsole('/check?subject=user%3Amira&permission=view&resource=planet%3Amars');
    expect(await screen.findByText(/The schema has no type planet/)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: /Who can/ })).not.toBeInTheDocument();
  });
});
