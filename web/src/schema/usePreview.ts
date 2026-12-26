import { useQuery, useQueryClient } from '@tanstack/react-query';
import { answer, type Api } from '../api/client';
import { useConsole } from '../app/console';
import type { Question } from '../checks/words';

/** Compares a draft with the schema in force. Changes nothing. */
const ask = (api: Api, source: string, checks: Question[]) => ({
  queryKey: ['preview', source, checks],
  queryFn: () => answer(api.POST('/v1/schema/preview', { body: { source, checks } })),
  // Long enough to get from the editor to the comparison. Coming back later compares again.
  gcTime: 5_000,
});

/** A preview is about one moment, so it is not refreshed while somebody reads it. */
export function usePreview(source: string | null, checks: Question[]) {
  const { api } = useConsole();
  return useQuery({ ...ask(api, source ?? '', checks), enabled: source !== null, staleTime: Infinity });
}

/** Asks again, whatever was asked before, and keeps the answer for the page that shows it. */
export function useNewPreview() {
  const { api } = useConsole();
  const queries = useQueryClient();
  return (source: string, checks: Question[]) => queries.query({ ...ask(api, source, checks), staleTime: 0 });
}
