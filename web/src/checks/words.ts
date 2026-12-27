import { type Member } from '../model/schema';
import { objectText, parseSet } from '../model/names';
import type { Exclusion, Reading, Way } from './explanation';

export interface Question {
  subject: string;
  permission: string;
  resource: string;
}

export const count = (number: number, one: string, many = `${one}s`) =>
  `${number.toLocaleString('en')} ${number === 1 ? one : many}`;

/** "a, b and c" */
export function listing(words: string[]): string {
  return words.length < 2 ? words.join('') : `${words.slice(0, -1).join(', ')} and ${words.at(-1) ?? ''}`;
}

const capital = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);

/** "can view document:roadmap", or "is a viewer of" for a relation, which is not something that one does. */
function has(kind: Member['kind'], { permission, resource }: Question): string {
  return kind === 'permission' ? `can ${permission} ${resource}` : `is ${permission} of ${resource}`;
}

export function sentence(reading: Reading, question: Question, kind: Member['kind'] = 'permission'): string {
  const { subject, permission, resource } = question;
  switch (reading.kind) {
    case 'allowed': {
      const relationships = new Set(reading.ways.flatMap(({ steps }) => steps.map(({ text }) => text)));
      const whole = reading.ways.every((way) => way.whole);
      if (relationships.size === 0) {
        return whole
          ? `${subject} is the set that was asked about.`
          : `${subject} ${has(kind, question)}. The reasons are too many to be shown.`;
      }
      const more = whole ? '' : ' and more that are not shown';
      const start = `${subject} ${has(kind, question)} through ${count(relationships.size, 'relationship')}${more}.`;
      return [start, notExcluded(reading.notExcluded, subject)].filter(Boolean).join(' ');
    }
    case 'excluded': {
      const { first, others } = reading;
      const end =
        first.onward.length === 0 && first.decisive
          ? `That comes before everything that would give ${permission}.`
          : others.length > 0
            ? `${count(others.length, 'other way is', 'other ways are')} stopped as well, and nothing else gives ${permission} on ${resource}.`
            : `Nothing else gives ${permission} on ${resource}.`;
      return `${subject} is ${excludedBy(first)}. ${end}`;
    }
    case 'no-match':
      return reading.needsAll === null
        ? `No relationship gives ${subject} ${permission} on ${resource}.`
        : `${capital(permission)} on ${resource} needs several things at once, and ${reading.needsAll} has no match for ${subject}.`;
  }
}

/** "blocked on folder:launch through group:contractors" */
export function excludedBy({ relation, object, way }: Exclusion): string {
  const through = way.steps.slice(0, -1).map(({ resource }) => objectText(resource));
  const where = `${relation} on ${objectText(object)}`;
  return through.length === 0 ? where : `${where} through ${listing(through)}`;
}

function notExcluded(sets: string[], subject: string): string {
  const [first, ...others] = sets.map(parseSet);
  if (!first) return '';
  return others.length === 0 && !first.name.includes('->') && first.object.type !== ''
    ? `${subject} is not ${first.name} on ${objectText(first.object)}.`
    : 'No exclusion applies.';
}

/** The reason in a few words, for a row of a table: "Owner of launch, the parent folder". */
export function inShort(reading: Reading): string {
  switch (reading.kind) {
    case 'allowed':
      return reading.ways.length > 1
        ? reading.ways.map(wayInShort).join('. ')
        : wayInShort(reading.ways[0] ?? { steps: [], whole: false });
    case 'excluded': {
      const text = `${reading.first.relation} on ${reading.first.object.id}`;
      return capital(text);
    }
    case 'no-match':
      return 'No relationship leads here';
  }
}

export function wayInShort({ steps, whole }: Way): string {
  const [first, second] = steps;
  if (!first) return whole ? 'The set itself' : 'Through more than can be shown';
  const between = steps.slice(0, -1).map(({ resource }) => resource.id);
  const last = steps.at(-1) ?? first;
  if (!whole) return `Through ${last.subject.id} and more that is not shown`;
  if (!second) return `${capital(first.relation)} of ${first.resource.id}`;
  if (steps.length === 2 && first.relation !== 'member') {
    const start = `${capital(first.relation)} of ${first.resource.id}`;
    return second.relation === 'parent' ? `${start}, the parent ${first.resource.type}` : start;
  }
  const shown =
    between.length > 4 ? [between[0] ?? '', `${between.length - 2} more`, between.at(-1) ?? ''] : between;
  return `Through ${listing(shown)}`;
}
