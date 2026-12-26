import type { Schemas } from '../api/client';
import { type Exclusion, read, rulesOf, wayOf } from '../checks/explanation';
import { count, excludedBy, listing, wayInShort } from '../checks/words';
import { parseObject } from '../model/names';
import type { MemberChange, Piece, TypeChange } from '../model/schema';
import type { MarkKind } from '../ui/Mark';

export type Compared = Schemas['Compared'];
type Answer = Schemas['Outcome']['answer'];

export const markOf = (answer: Answer): MarkKind =>
  answer === 'ALLOWED' ? 'allow' : answer === 'DENIED' ? 'deny' : 'none';

/** Why some results change, for one subject and one cause. */
export interface Reason {
  key: string;
  mark: MarkKind;
  title: string;
  text: string;
  /** Changed rules that took part in the new answer. */
  rules: { name: string; pieces: Piece[] }[];
  relationships: string[];
}

/** Results of the same subject and permission that change for the same cause are told once. */
export function reasonsFor(checks: Compared[], types: TypeChange[], before: number): Reason[] {
  const groups = new Map<string, { check: Compared; resources: string[] }>();
  for (const check of checks.filter(({ changed }) => changed)) {
    const cause = causeOf(check, types, before);
    const key = [
      check.subject,
      check.permission,
      check.before.answer,
      check.after.answer,
      cause.text,
      ...cause.relationships,
    ].join('\n');
    const group = groups.get(key) ?? { check, resources: [] };
    group.resources.push(check.resource);
    groups.set(key, group);
  }
  return [...groups].map(([key, { check, resources }]) => ({
    key,
    mark: markOf(check.after.answer),
    title: `${check.subject} ${verb(check)} ${check.permission} on ${together(resources, checks, check.permission)}`,
    ...causeOf(check, types, before),
  }));
}

function verb({ before, after }: Compared): string {
  if (before.answer === 'ERROR' && after.answer === 'DENIED') return 'is now denied';
  return after.answer === 'ALLOWED' ? 'gains' : after.answer === 'DENIED' ? 'loses' : 'gets no answer for';
}

/** "both documents" only if there are no others among the samples. */
function together(resources: string[], checks: Compared[], permission: string): string {
  const [first = '', second] = resources;
  if (second === undefined) return first;
  const { type } = parseObject(first);
  const asked = new Set(
    checks
      .filter((check) => check.permission === permission && parseObject(check.resource).type === type)
      .map(({ resource }) => resource),
  );
  if (resources.length === 2 && asked.size === 2) return `both ${type}s`;
  return resources.length <= 3 ? listing(resources) : count(resources.length, 'resource');
}

function causeOf(
  check: Compared,
  types: TypeChange[],
  before: number,
): Omit<Reason, 'key' | 'mark' | 'title'> {
  const { after } = check;
  if (after.answer === 'ERROR' || !after.explanation) {
    return { text: after.problem ?? 'The service did not say why.', rules: [], relationships: [] };
  }
  const changed = rulesOf(after.explanation).flatMap((rule): ChangedRule[] => {
    const change = changeOf(types, rule);
    return change ? [{ ...change, rule }] : [];
  });
  const show = (rules: ChangedRule[]) =>
    rules.slice(0, 3).map(({ rule, pieces }) => ({ name: rule, pieces }));
  const reading = read(after.explanation, check.subject);
  const shown = show(changed);

  if (reading.kind === 'excluded') {
    const { first } = reading;
    const here = changed.filter(({ rule }) => rule.startsWith(`${first.object.type}.`));
    return {
      text: `${check.subject} is ${excludedBy(first)}. ${newExclusion(first, here, before)}`.trim(),
      rules: show(here),
      relationships: first.way.steps.map(({ text }) => text),
    };
  }
  if (reading.kind === 'allowed') {
    const [way] = reading.ways;
    const first = way?.steps[0];
    return {
      text: way ? `${wayInShort(way)}.` : '',
      rules: shown,
      relationships: first ? [first.text] : [],
    };
  }
  const old = check.before.explanation ? read(check.before.explanation, check.subject) : null;
  const way = old?.kind === 'allowed' ? wayOf(old) : undefined;
  return {
    text: way
      ? `In version ${before} it came from this: ${wayInShort(way)}. That does not count any more.`
      : 'No relationship leads there any more.',
    rules: shown,
    relationships: way?.steps[0] ? [way.steps[0].text] : [],
  };
}

type ChangedRule = MemberChange & { rule: string };

/** Whether the exclusion itself is new, which is the usual reason why a stored block starts to count. */
function newExclusion({ relation }: Exclusion, rules: ChangedRule[], before: number): string {
  const has = (pieces: Piece[]) => pieces.some(({ text }) => text.split(/[ ()]+/).includes(relation));
  const added = rules.find(
    ({ state, pieces }) =>
      state === 'changed' &&
      has(pieces.filter((piece) => piece.state === 'added')) &&
      !has(pieces.filter((piece) => piece.state !== 'added')),
  );
  return added ? `Version ${before} does not look at that in ${added.rule}.` : '';
}

function changeOf(types: TypeChange[], rule: string): MemberChange | undefined {
  const [type, name] = rule.split('.');
  const change = types.find((one) => one.name === type)?.members.find((one) => one.name === name);
  return change && change.state !== 'same' ? change : undefined;
}
