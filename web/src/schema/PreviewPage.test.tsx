import { screen, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import type { Schemas } from '../api/client';
import { SAMPLE_DRAFT } from '../app/sample';
import { openConsole } from '../test/console';
import { blockedAbove, outcome } from '../test/explanations';
import { problem, schema, service } from '../test/service';
import { loadDraft, saveDraft } from './draft';

const samples = ['view', 'edit'].map((permission) => ({
  subject: 'user:kit',
  permission,
  resource: 'document:roadmap',
}));
const compared: Schemas['Compared'][] = [
  {
    ...(samples[0] as (typeof samples)[number]),
    before: outcome('ALLOWED'),
    after: outcome('DENIED', blockedAbove),
    changed: true,
  },
  {
    ...(samples[1] as (typeof samples)[number]),
    before: outcome('DENIED'),
    after: outcome('DENIED'),
    changed: false,
  },
];
const preview = (more: Partial<Schemas['Preview']> = {}) =>
  http.post('*/v1/schema/preview', () =>
    HttpResponse.json({ version: 3, token: 'wt_21', misfits: [], checks: compared, changed: 1, ...more }),
  );

describe('the preview of a draft', () => {
  beforeEach(() => {
    saveDraft('lantern', { source: SAMPLE_DRAFT, samples });
    service.use(preview());
  });

  it('shows what changes, why, and what is new in the schema', async () => {
    await openConsole('/schema/preview');
    expect(
      await screen.findByRole('heading', { name: 'Version 4 changes 1 of 2 sample checks' }),
    ).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /user:kit/ })).toHaveTextContent('Denywas Allow');
    expect(screen.getByText('user:kit loses view on document:roadmap')).toBeInTheDocument();
    expect(screen.getByText('Two parts are added in version 4. Nothing is removed.')).toBeInTheDocument();
  });

  it('activates only after a confirmation, against the version that was compared', async () => {
    let sent: unknown;
    service.use(
      http.put('*/v1/schema', async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json({ ...schema, version: 4, source: SAMPLE_DRAFT });
      }),
    );
    const user = await openConsole('/schema/preview');
    await user.click(await screen.findByRole('button', { name: 'Activate version 4' }));
    const dialog = within(screen.getByRole('dialog', { name: 'Activate version 4?' }));
    expect(sent).toBeUndefined();
    await user.click(dialog.getByRole('button', { name: 'Activate version 4' }));
    expect(await screen.findByRole('heading', { name: 'Version 4 is active' })).toBeInTheDocument();
    expect(sent).toEqual({ source: SAMPLE_DRAFT, expectedVersion: 3 });
    expect(loadDraft('lantern')).toEqual({ source: null, samples });
  });

  it('changes nothing if somebody else was faster, and compares again', async () => {
    service.use(
      http.put('*/v1/schema', () =>
        problem(409, 'schema_changed', 'Version 4 is in force and not version 3.'),
      ),
    );
    const user = await openConsole('/schema/preview');
    await user.click(await screen.findByRole('button', { name: 'Activate version 4' }));
    const dialog = within(screen.getByRole('dialog'));
    await user.click(dialog.getByRole('button', { name: 'Activate version 4' }));
    expect(await dialog.findByRole('alert')).toHaveTextContent('Not activated.');
    expect(dialog.queryByRole('button', { name: /Activate/ })).not.toBeInTheDocument();

    service.use(
      preview({ version: 4 }),
      http.get('*/v1/schema', () => HttpResponse.json({ ...schema, version: 4 })),
    );
    await user.click(dialog.getByRole('button', { name: 'Compare again' }));
    expect(await screen.findByRole('button', { name: 'Activate version 5' })).toBeInTheDocument();
  });

  it('offers no activation if stored relationships do not fit', async () => {
    service.use(
      preview({ checks: [], changed: 0, misfits: ['document:a#viewer@user:b: document has no viewer.'] }),
    );
    await openConsole('/schema/preview');
    expect(await screen.findByRole('heading', { name: /does not fit/ })).toBeInTheDocument();
    expect(screen.getByText('document:a#viewer@user:b')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Activate/ })).not.toBeInTheDocument();
  });

  it('does not call an untried version harmless', async () => {
    service.use(preview({ checks: [], changed: 0 }));
    await openConsole('/schema/preview');
    expect(await screen.findByRole('heading', { name: 'Version 4 was not tried yet' })).toBeInTheDocument();
  });
});

describe('the editor of a draft', () => {
  it('names the line that the service does not understand', async () => {
    service.use(
      http.post('*/v1/schema/preview', () =>
        problem(422, 'invalid_schema', 'The schema has mistakes.', {
          problems: [{ line: 2, column: 5, message: 'There is no relation owner.' }],
        }),
      ),
    );
    const user = await openConsole('/schema/draft');
    await user.click(await screen.findByRole('button', { name: 'Preview the changes' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('There is no relation owner.');
    await user.click(screen.getByRole('button', { name: 'Line 2' }));
    const editor = screen.getByLabelText<HTMLTextAreaElement>(/^Schema/);
    expect(editor.value.slice(editor.selectionStart, editor.selectionEnd)).toBe('type group {');
  });

  it('does not send samples that it cannot read', async () => {
    const user = await openConsole('/schema/draft');
    await user.type(await screen.findByLabelText(/^Sample checks/), 'user:mira view');
    await user.click(screen.getByRole('button', { name: 'Preview the changes' }));
    expect(screen.getByText(/^Line 1:/)).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Draft of version 4' })).toBeInTheDocument();
  });
});
