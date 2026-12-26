import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { openConsole } from '../test/console';
import { KEY, problem, service } from '../test/service';
import { App } from './App';

const kept = () => sessionStorage.getItem('wayleave.key');

describe('signing in', () => {
  it('takes a key, and keeps it in this tab and out of the address', async () => {
    render(<App config={{ sampleKey: '' }} />);
    expect(screen.queryByRole('button', { name: 'Open the sample tenant' })).not.toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('API key'), ` ${KEY} {Enter}`);
    expect(await screen.findByRole('navigation')).toBeInTheDocument();
    expect(kept()).toBe(KEY);
    expect(window.location.href).not.toContain(KEY);
    expect(localStorage).toHaveLength(0);
  });

  it('says that a key is not accepted, and forgets it', async () => {
    render(<App config={{ sampleKey: '' }} />);
    await userEvent.type(screen.getByLabelText('API key'), 'wrong{Enter}');
    expect(await screen.findByRole('alert')).toHaveTextContent('does not accept this key');
    expect(kept()).toBeNull();
  });

  it('does not blame the key if the service is silent', async () => {
    service.use(http.get('*/v1/me', () => HttpResponse.error()));
    render(<App config={{ sampleKey: '' }} />);
    await userEvent.type(screen.getByLabelText('API key'), `${KEY}{Enter}`);
    expect(await screen.findByRole('alert')).toHaveTextContent('did not answer');
  });

  it('offers the sample tenant if there is one', async () => {
    render(<App config={{ sampleKey: KEY }} />);
    await userEvent.click(screen.getByRole('button', { name: 'Open the sample tenant' }));
    expect(await screen.findByRole('navigation')).toBeInTheDocument();
    expect(screen.getByText('Sample data')).toBeInTheDocument();
  });

  it('ends when the key is refused later', async () => {
    await openConsole('/keys');
    await screen.findByText('Docs app');
    service.use(http.get('*/v1/relationships', () => problem(401, 'unauthenticated', 'No.')));
    await userEvent.click(screen.getByRole('link', { name: 'Relationships' }));
    expect(await screen.findByLabelText('API key')).toBeInTheDocument();
    expect(kept()).toBeNull();
  });

  it('ends when somebody signs out', async () => {
    await openConsole('/check');
    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(await screen.findByLabelText('API key')).toBeInTheDocument();
    expect(kept()).toBeNull();
  });
});

describe('roles', () => {
  it('a reader sees no way to change anything', async () => {
    await openConsole('/relationships', 'READER');
    expect(await screen.findByRole('heading', { name: 'Relationships' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Add a relationship' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Keys' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Audit log' })).not.toBeInTheDocument();
  });

  it('a writer changes relationships and not the schema', async () => {
    const user = await openConsole('/relationships', 'WRITER');
    expect(await screen.findByRole('button', { name: 'Add a relationship' })).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Schema' }));
    expect(await screen.findByRole('heading', { name: 'Version 3 is in force' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Draft a new version' })).not.toBeInTheDocument();
  });

  it.each(['/keys', '/audit', '/schema/draft', '/schema/preview'])(
    'a writer who opens %s is told what it needs, and nothing is asked',
    async (path) => {
      service.use(
        ...['keys', 'audit', 'schema/versions'].map((name) =>
          http.get(`*/v1/${name}`, () => {
            throw new Error('A writer may not ask this');
          }),
        ),
      );
      await openConsole(path, 'WRITER');
      await waitFor(() => {
        expect(screen.getByRole('main')).toHaveTextContent(/admin key/);
      });
    },
  );
});
