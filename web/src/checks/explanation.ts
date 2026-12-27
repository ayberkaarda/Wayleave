import type { Schemas } from '../api/client';
import { objectText, type ObjectRef, parseRelationship, parseSet, type Relationship } from '../model/names';

export type Explanation = Schemas['Explanation'];

/** One way from the subject to a set, in walking order: the first relationship names the subject. */
export interface Way {
  steps: Relationship[];
  /** False if the service left out a part, so the steps do not reach the subject. */
  whole: boolean;
}

/** An object that would have been next on the way, had the subject not been excluded before it. */
export interface Onward {
  object: ObjectRef;
  /** The relation that leads there, or null if the service does not say which one. */
  relation: string | null;
}

/** Somebody who is taken out of a permission, for example a blocked user. */
export interface Exclusion {
  /** The set that the subject is in, `document:roadmap#blocked`. */
  set: string;
  object: ObjectRef;
  /** A name, or a rule such as `blocked & flagged` if it takes more than one. */
  relation: string;
  way: Way;
  /** All ways, if the rule needs more than one. */
  ways: Way[];
  onward: Onward[];
  /** Whether nothing else could have led to a "yes". False in one part of a rule with other parts. */
  decisive: boolean;
}

/** What an explanation says, in the terms of the picture. */
export type Reading =
  | { kind: 'allowed'; ways: Way[]; notExcluded: string[] }
  | { kind: 'excluded'; first: Exclusion; others: Exclusion[] }
  | { kind: 'no-match'; needsAll: string | null };

export function read(explanation: Explanation, subject: string): Reading {
  if (explanation.allowed) {
    return {
      kind: 'allowed',
      ways: waysOf(explanation, subject),
      notExcluded: unique(exclusionsWithoutMatch(explanation)),
    };
  }
  const [first, ...others] = exclusions(
    explanation,
    subject,
    [{ object: parseSet(explanation.question).object, relation: null }],
    true,
  );
  return first
    ? { kind: 'excluded', first, others }
    : { kind: 'no-match', needsAll: missingPart(explanation) };
}

/** More than one way only if a rule needs all of its parts. */
function waysOf(explanation: Explanation, subject: string): Way[] {
  const collect = (node: Explanation, above: string[]): Way[] => {
    const path = [...above, ...node.path];
    const reasons = node.because.filter((reason) => reason.allowed);
    if (reasons.length > 0) return reasons.flatMap((reason) => collect(reason, path));
    // The service writes from the resource to the subject.
    const steps = path.map(parseRelationship).reverse();
    const reached = node.question === subject || (steps[0] !== undefined && names(steps[0], node, subject));
    return [{ steps, whole: reached }];
  };
  const ways = new Map(
    collect(explanation, []).map((way) => [way.steps.map(({ text }) => text).join(), way]),
  );
  return [...ways.values()];
}

/** Whether a way begins at the subject. The parent of an arrow can be the subject itself: `group:eng` in `parent->member`. */
function names(first: Relationship, node: Explanation, subject: string): boolean {
  if (first.text.endsWith(`@${subject}`)) return true;
  const [, target] = parseSet(node.question).name.split('->');
  return (
    target !== undefined &&
    first.subjectRelation === null &&
    `${objectText(first.subject)}#${target}` === subject
  );
}

/** In a "yes", the parts that say "no" are the exclusions that did not apply. */
function exclusionsWithoutMatch(node: Explanation): string[] {
  if (!node.allowed) return [];
  return node.because.flatMap((reason) =>
    reason.allowed ? exclusionsWithoutMatch(reason) : [reason.question],
  );
}

/** In a "no", the parts that say "yes" are the reasons why the subject was taken out. */
function exclusions(node: Explanation, subject: string, trail: Onward[], decisive: boolean): Exclusion[] {
  const only = decisive && node.because.length === 1;
  return node.because.flatMap((reason) => {
    const next = follow(trail, node, reason);
    if (!reason.allowed) return exclusions(reason, subject, next, only);
    const asked = parseSet(reason.question);
    // A part of a rule has no object of its own. It is about the one that the rule belongs to.
    const isSet = reason.question.includes('#');
    const object = isSet ? asked.object : (next.at(-1)?.object ?? asked.object);
    const ways = waysOf(reason, subject);
    return ways.slice(0, 1).map((way) => ({
      set: isSet ? reason.question : `${objectText(object)}#${reason.question}`,
      object,
      relation: isSet ? asked.name : reason.question,
      way,
      ways,
      onward: onwardFrom(next, object),
      decisive: only,
    }));
  });
}

/** Remembers how the question moved from one object to another on its way down. */
function follow(trail: Onward[], node: Explanation, reason: Explanation): Onward[] {
  if (!reason.question.includes('#')) return trail;
  const { object } = parseSet(reason.question);
  const here = trail.at(-1);
  if (here && objectText(here.object) === objectText(object)) return trail;
  const arrow = parseSet(node.question).name.split('->');
  return [...trail, { object, relation: arrow.length === 2 ? (arrow[0] ?? null) : null }];
}

/** The objects between the excluding one and the resource. Each one names the relation that leads to it. */
function onwardFrom(trail: Onward[], object: ObjectRef): Onward[] {
  const place = trail.findIndex((one) => objectText(one.object) === objectText(object));
  return trail
    .slice(0, Math.max(place, 0))
    .map(({ object: before }, index) => ({ object: before, relation: trail[index + 1]?.relation ?? null }))
    .reverse();
}

/** A rule with `&` denies as soon as one part has no match. Naming that part says more than "no relationship". */
function missingPart(node: Explanation): string | null {
  const [part, ...rest] = node.because;
  if (!part || rest.length > 0) return null;
  return needsAll(node.rule === '' ? node.question : node.rule) ? part.question : missingPart(part);
}

/** Whether `&` joins the outermost parts of a rule. The language does not mix operators without parentheses. */
function needsAll(rule: string): boolean {
  let depth = 0;
  for (const character of rule) {
    if (character === '(') depth++;
    else if (character === ')') depth--;
    else if (character === '&' && depth === 0) return true;
  }
  return false;
}

/** Every set that was looked at and has no relationship that leads to the subject. */
export function withoutMatch(explanation: Explanation): string[] {
  const collect = (node: Explanation): string[] => {
    if (node.allowed || node.because.length > 0) return node.because.flatMap(collect);
    return node.question.includes('#') ? [node.question] : [];
  };
  return unique(collect(explanation));
}

/** The rules that took part, as `type.permission`, in the order in which they were asked. */
export function rulesOf(explanation: Explanation): string[] {
  const collect = (node: Explanation): string[] => {
    const { object, name } = parseSet(node.question);
    return [...(node.rule === '' ? [] : [`${object.type}.${name}`]), ...node.because.flatMap(collect)];
  };
  return unique(collect(explanation));
}

/** What was asked about each object, `folder:launch` to `view`. */
export function askedOf(explanation: Explanation): Map<string, string> {
  const asked = new Map<string, string>();
  const collect = (node: Explanation) => {
    const { object, name } = parseSet(node.question);
    if (node.rule !== '' && !asked.has(objectText(object))) asked.set(objectText(object), name);
    node.because.forEach(collect);
  };
  collect(explanation);
  return asked;
}

const unique = (texts: string[]) => [...new Set(texts)];

/** One way of a "yes" stands for all when only a few words are wanted. */
export const wayOf = (reading: Reading): Way | undefined =>
  reading.kind === 'allowed' ? reading.ways[0] : reading.kind === 'excluded' ? reading.first.way : undefined;
