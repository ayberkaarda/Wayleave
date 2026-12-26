import { useEffect, useState } from 'react';

/** Copies a text that is shown next to it. */
export function Copy({ text, what }: { text: string; what: string }) {
  const [state, setState] = useState<'idle' | 'copied' | 'failed'>('idle');

  useEffect(() => {
    if (state !== 'copied') return;
    const timer = setTimeout(() => {
      setState('idle');
    }, 2_000);
    return () => {
      clearTimeout(timer);
    };
  }, [state]);

  return (
    <button
      type="button"
      className="link nowrap"
      onClick={() => {
        // Only a page with https or localhost may write to the clipboard.
        Promise.resolve()
          .then(() => navigator.clipboard.writeText(text))
          .then(
            () => {
              setState('copied');
            },
            () => {
              setState('failed');
            },
          );
      }}
    >
      <span role="status">
        {state === 'copied' ? 'Copied' : state === 'failed' ? 'Select it to copy' : `Copy ${what}`}
      </span>
    </button>
  );
}
