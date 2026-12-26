import { useSyncExternalStore } from 'react';
import { useConsole } from '../app/console';

export function useWatch() {
  const { watch } = useConsole();
  return { watch, ...useSyncExternalStore(watch.subscribe, watch.state) };
}
