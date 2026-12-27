import { useInfiniteQuery, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useConsole } from '../app/console';
import type { Question } from '../checks/words';
import { parseSchema } from '../model/schema';
import { answer, Refused, type Schemas } from './client';

export type Consistency = Schemas['Consistency'];
export type RelationshipItem = Schemas['Item'];
export type AuditEntry = Schemas['Entry'];
export type Key = Schemas['KeyView'];
export type SchemaVersion = Schemas['VersionView'];

/** The schema in force, or null if the tenant has none yet. */
export function useSchema() {
  const { api } = useConsole();
  const query = useQuery({
    queryKey: ['schema'],
    queryFn: () =>
      answer(api.GET('/v1/schema')).catch((error: unknown) => {
        if (error instanceof Refused && error.status === 404) return null;
        throw error;
      }),
  });
  const source = query.data?.source;
  const types = useMemo(() => (source === undefined ? [] : parseSchema(source)), [source]);
  return { ...query, types };
}

export function useVersions(enabled: boolean) {
  const { api } = useConsole();
  return useInfiniteQuery({
    queryKey: ['schema', 'versions'],
    queryFn: ({ pageParam }) =>
      answer(
        api.GET('/v1/schema/versions', {
          params: { query: { limit: 10, ...(pageParam === null ? {} : { cursor: pageParam }) } },
        }),
      ),
    initialPageParam: null as number | null,
    getNextPageParam: (page) => page.nextCursor,
    enabled,
  });
}

/**
 * One check. An answer belongs to the moment in which somebody asked, so it is never refreshed on its own: `asked` counts
 * how often the button was pressed.
 */
export function useCheck(question: Question | null, consistency: Consistency, asked: number) {
  const { api } = useConsole();
  return useQuery({
    queryKey: ['check', question, consistency, asked],
    queryFn: () => answer(api.POST('/v1/check', { body: { ...(question as Question), consistency } })),
    enabled: question !== null,
    staleTime: Infinity,
    gcTime: 0,
  });
}

export function useExpand(question: Omit<Question, 'subject'> | null, asked: number) {
  const { api } = useConsole();
  return useQuery({
    queryKey: ['expand', question, asked],
    queryFn: () => answer(api.POST('/v1/expand', { body: question as Omit<Question, 'subject'> })),
    enabled: question !== null,
    staleTime: Infinity,
    gcTime: 0,
  });
}

/** Who has the permission. All pages are about the state of the first one. */
export function useSubjects(resource: string, permission: string, type: string) {
  const { api } = useConsole();
  return useInfiniteQuery({
    queryKey: ['subjects', resource, permission, type],
    queryFn: ({ pageParam }) =>
      answer(
        api.POST('/v1/list-subjects', {
          body: {
            resource,
            permission,
            type,
            limit: 200,
            ...(pageParam === null ? {} : { cursor: pageParam }),
          },
        }),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
    staleTime: Infinity,
    // Whoever comes back to the page gets a new answer, so the list below it must be new as well.
    refetchOnMount: 'always',
    enabled: type !== '',
  });
}

/** The reasons for several subjects, each from a check of its own about a state that is not older than the list. */
export function useReasons(subjects: string[], resource: string, permission: string, token: string) {
  const { api } = useConsole();
  return useQueries({
    queries: subjects.map((subject) => ({
      queryKey: ['reason', subject, resource, permission, token],
      queryFn: () =>
        answer(
          api.POST('/v1/check', {
            body: { subject, resource, permission, consistency: { mode: 'AT_LEAST' as const, token } },
          }),
        ),
      staleTime: Infinity,
    })),
  });
}

/** The relationships of some objects, as they are now. */
export function useNeighbours(objects: { type: string; id: string }[], enabled: boolean) {
  const { api } = useConsole();
  return useQueries({
    queries: objects.map(({ type, id }) => ({
      queryKey: ['relationships', 'of', type, id],
      queryFn: () =>
        answer(
          api.GET('/v1/relationships', { params: { query: { objectType: type, objectId: id, limit: 100 } } }),
        ),
      enabled,
    })),
  });
}

export interface RelationshipFilter {
  objectType: string;
  objectId: string;
  relation: string;
  subjectType: string;
  subjectId: string;
}

export function useRelationships(filter: RelationshipFilter) {
  const { api } = useConsole();
  return useInfiniteQuery({
    queryKey: ['relationships', 'list', filter],
    queryFn: ({ pageParam }) =>
      answer(
        api.GET('/v1/relationships', {
          params: { query: { ...given(filter), ...(pageParam === null ? {} : { cursor: pageParam }) } },
        }),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
}

export interface AuditFilter {
  resource: string;
  subject: string;
  actor: string;
  action: AuditEntry['action'] | '';
}

export function useAudit({ action, ...texts }: AuditFilter) {
  const { api } = useConsole();
  return useInfiniteQuery({
    queryKey: ['audit', action, texts],
    queryFn: ({ pageParam }) =>
      answer(
        api.GET('/v1/audit', {
          params: {
            query: {
              ...given(texts),
              ...(action === '' ? {} : { action }),
              ...(pageParam === null ? {} : { cursor: pageParam }),
            },
          },
        }),
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
}

export function useKeys(enabled = true) {
  const { api } = useConsole();
  return useQuery({ queryKey: ['keys'], queryFn: () => answer(api.GET('/v1/keys')), enabled });
}

/** After a change, everything that was read may be out of date. */
export function useRefresh() {
  const queries = useQueryClient();
  return () => {
    for (const kind of ['relationships', 'subjects', 'reason', 'audit', 'keys', 'schema', 'preview']) {
      void queries.invalidateQueries({ queryKey: [kind] });
    }
  };
}

/** Only what somebody filled in. An empty text would be compared with. */
function given<T extends object>(filter: T): Partial<T> {
  return Object.fromEntries(Object.entries(filter).filter(([, value]) => value !== '')) as Partial<T>;
}
