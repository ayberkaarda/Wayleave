import type { ReactNode } from 'react';
import { useConsole } from './console';
import { Message } from '../ui/Message';

/** The service refuses these pages to other keys, so the console says so instead of asking. */
export function AdminOnly({ what, page }: { what: string; page: ReactNode }) {
  const { can, me } = useConsole();
  if (can('ADMIN')) return page;
  return (
    <Message title="This needs an admin key" heading="h1">
      <p>
        {what} is for admins. The key “{me.keyName}” is a {me.role.toLowerCase()} key.
      </p>
    </Message>
  );
}
