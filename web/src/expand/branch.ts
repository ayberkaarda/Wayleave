import type { Schemas } from '../api/client';
import { parseSet } from '../model/names';

export type SubjectTree = Schemas['SubjectTree'];

/** A set of subjects, the way it is shown. */
export interface Branch {
  /** `folder:launch#view`, or a part of a rule. */
  of: string;
  /** Null for a part of a rule, which belongs to the object above it. */
  object: string | null;
  name: string;
  /** How the parts combine. "one" has nothing to combine. */
  kind: 'one' | 'any' | 'all' | 'except' | 'repeated';
  subjects: string[];
  parts: Branch[];
  /** Parts that nobody is in, by name. */
  nobody: string[];
}

/**
 * Turns the answer into something that can be read: a rule inside of a rule becomes a part of it, and what nobody is in
 * is only named. Parts of `&` and `-` always stay, because there an empty part changes the result.
 */
export function branch(tree: SubjectTree): Branch {
  const { object, name } = tree.of.includes('#') ? parseSet(tree.of) : { object: null, name: tree.of };
  const base = {
    of: tree.of,
    object: object ? `${object.type}:${object.id}` : null,
    name,
    subjects: tree.subjects,
  };
  if (tree.kind === 'REPEATED') return { ...base, kind: 'repeated', parts: [], nobody: [] };
  if (tree.kind !== 'UNION') {
    return {
      ...base,
      kind: tree.kind === 'EXCLUSION' ? 'except' : 'all',
      parts: tree.parts.map(branch),
      nobody: [],
    };
  }
  const parts = tree.parts.flatMap(flatten);
  const kept = parts.filter((part) => !isEmpty(part));
  return {
    ...base,
    kind: kept.length + (tree.subjects.length > 0 ? 1 : 0) > 1 ? 'any' : 'one',
    parts: kept.map(branch),
    nobody: parts.filter(isEmpty).map(({ of }) => (of.includes('#') ? parseSet(of).name : of)),
  };
}

/** `a + b` in a union says nothing of its own. */
const flatten = (tree: SubjectTree): SubjectTree[] =>
  tree.kind === 'UNION' && !tree.of.includes('#') && tree.subjects.length === 0
    ? tree.parts.flatMap(flatten)
    : [tree];

const isEmpty = (tree: SubjectTree): boolean =>
  tree.kind === 'UNION' && tree.subjects.length === 0 && tree.parts.every(isEmpty);

/** Every subject that is named, also those that are taken out again. */
export function named(tree: SubjectTree): Set<string> {
  const found = new Set(tree.subjects);
  tree.parts.forEach((part) => {
    named(part).forEach((subject) => found.add(subject));
  });
  return found;
}
