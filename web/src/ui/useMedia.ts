import { useCallback, useSyncExternalStore } from 'react';

export function useMedia(condition: string): boolean {
  const subscribe = useCallback(
    (changed: () => void) => {
      const query = window.matchMedia(condition);
      query.addEventListener('change', changed);
      return () => {
        query.removeEventListener('change', changed);
      };
    },
    [condition],
  );
  return useSyncExternalStore(subscribe, () => window.matchMedia(condition).matches);
}

/** True on a phone, where some things start folded. */
export const useNarrow = () => useMedia('(max-width: 56.24rem)');
