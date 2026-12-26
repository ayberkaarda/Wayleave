import { Link } from 'react-router';
import { Message } from '../ui/Message';
import { useTitle } from './console';

export function PageNotFound() {
  useTitle('Page not found');
  return (
    <Message title="There is no such page" heading="h1">
      <Link to="/check">Go to Check</Link>
    </Message>
  );
}

export function PageCrashed() {
  useTitle('Something went wrong');
  return (
    <main className="page">
      <Message title="Something went wrong here" heading="h1">
        <p>The page could not be shown. Nothing was changed by this.</p>
        <button
          type="button"
          className="button"
          onClick={() => {
            window.location.reload();
          }}
        >
          Load it again
        </button>
      </Message>
    </main>
  );
}
