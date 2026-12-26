import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from '../app/App';
import type { Role } from '../auth/session';
import { asRole, KEY, service } from './service';

/** Opens a page of the console with a key that is already known in this tab. */
export async function openConsole(path: string, role: Role = 'ADMIN') {
  service.use(asRole(role));
  sessionStorage.setItem('wayleave.key', KEY);
  window.history.replaceState(null, '', path);
  render(<App config={{ sampleKey: '' }} />);
  await screen.findByRole('navigation');
  return userEvent.setup();
}
