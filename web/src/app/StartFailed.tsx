import { Message } from '../ui/Message';

/** Not even the settings arrived. */
export function StartFailed() {
  return (
    <main className="page">
      <Message title="The console could not start" heading="h1">
        <p>The web server did not answer.</p>
        <button
          type="button"
          className="button"
          onClick={() => {
            window.location.reload();
          }}
        >
          Try again
        </button>
      </Message>
    </main>
  );
}
