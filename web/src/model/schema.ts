/** What a type defines. `text` is written the way the service writes rules: one space around each operator. */
export interface Member {
  name: string;
  kind: 'relation' | 'permission';
  text: string;
}

export interface Type {
  name: string;
  members: Member[];
}

/**
 * Reads a schema that the service has accepted, to show it and to offer its names. It does not validate: that is up to
 * the service, and a text that it would refuse gives whatever could be read.
 */
export function parseSchema(source: string): Type[] {
  const tokens = source.replace(/\/\/[^\n\r]*/g, '').match(/[a-z][a-z0-9_]*|->|[^\sa-z]/g) ?? [];
  const types: Type[] = [];
  let next = 0;
  while (next < tokens.length) {
    if (tokens[next] !== 'type') {
      next++;
      continue;
    }
    const type: Type = { name: tokens[next + 1] ?? '', members: [] };
    types.push(type);
    next += 3;
    while (next < tokens.length && tokens[next] !== '}') {
      const kind = tokens[next];
      if (kind !== 'relation' && kind !== 'permission') {
        next++;
        continue;
      }
      const name = tokens[next + 1] ?? '';
      const start = next + 3;
      next = start;
      while (next < tokens.length && !endsMember(tokens, next, start)) next++;
      type.members.push({ name, kind, text: write(tokens.slice(start, next)) });
    }
    next++;
  }
  return types;
}

/** A relation may be called `relation`, so a new member starts only where the text before it is complete. */
function endsMember(tokens: string[], at: number, start: number): boolean {
  const token = tokens[at];
  if (token === '}') return true;
  const before = tokens[at - 1] ?? '';
  return (
    at > start &&
    (token === 'relation' || token === 'permission') &&
    /^[a-z)]/.test(before) &&
    /^[a-z]/.test(tokens[at + 1] ?? '')
  );
}

function write(tokens: string[]): string {
  return tokens
    .join(' ')
    .replace(/ (#|->) /g, '$1')
    .replace(/\( /g, '(')
    .replace(/ \)/g, ')');
}

export const findType = (types: Type[], name: string) => types.find((type) => type.name === name);

export const findMember = (types: Type[], type: string, name: string) =>
  findType(types, type)?.members.find((member) => member.name === name);

/** The types that a stored relation accepts as single subjects, the ones that are named most often first. */
export function subjectTypes(types: Type[]): string[] {
  const counts = new Map<string, number>();
  for (const { members } of types) {
    for (const member of members) {
      if (member.kind === 'permission') continue;
      for (const accepted of member.text.split(' | ')) {
        if (!accepted.includes('#')) counts.set(accepted, (counts.get(accepted) ?? 0) + 1);
      }
    }
  }
  return [...counts].toSorted((a, b) => b[1] - a[1]).map(([name]) => name);
}

/** Everything of the same object that the rule of a permission looks at, directly or through other permissions. */
export function usedBy(types: Type[], type: string, permission: string): Set<string> {
  const used = new Set<string>([permission]);
  for (const name of used) {
    const member = findMember(types, type, name);
    if (member?.kind !== 'permission') continue;
    // Of `parent->view` only `parent` is about this object.
    for (const part of member.text.replace(/->[a-z0-9_]+/g, '').match(/[a-z][a-z0-9_]*/g) ?? [])
      used.add(part);
  }
  return used;
}

/** A piece of a text that both versions have, or only one of them. */
export interface Piece {
  text: string;
  state: 'same' | 'added' | 'removed';
}

export interface MemberChange {
  name: string;
  kind: Member['kind'];
  state: 'same' | 'added' | 'removed' | 'changed';
  pieces: Piece[];
}

export interface TypeChange {
  name: string;
  state: 'same' | 'added' | 'removed';
  members: MemberChange[];
}

/** What a new version does to each type, in the order of the new text. What is gone comes last. */
export function compareSchemas(before: Type[], after: Type[]): TypeChange[] {
  const whole = (type: Type, state: 'added' | 'removed'): TypeChange => ({
    name: type.name,
    state,
    members: type.members.map((member) => wholeMember(member, state)),
  });
  return [
    ...after.map((type): TypeChange => {
      const old = findType(before, type.name);
      return old
        ? { name: type.name, state: 'same', members: compareMembers(old.members, type.members) }
        : whole(type, 'added');
    }),
    ...before.filter(({ name }) => !findType(after, name)).map((type) => whole(type, 'removed')),
  ];
}

const wholeMember = ({ name, kind, text }: Member, state: 'same' | 'added' | 'removed'): MemberChange => ({
  name,
  kind,
  state,
  pieces: [{ text, state }],
});

function compareMembers(before: Member[], after: Member[]): MemberChange[] {
  return [
    ...after.map((member) => {
      const old = before.find(({ name }) => name === member.name);
      if (!old) return wholeMember(member, 'added');
      if (old.kind === member.kind && old.text === member.text) return wholeMember(member, 'same');
      return { ...member, state: 'changed' as const, pieces: comparePieces(old.text, member.text) };
    }),
    ...before
      .filter(({ name }) => !after.some((member) => member.name === name))
      .map((member) => wholeMember(member, 'removed')),
  ];
}

/** Comparing takes memory for each pair of parts. Nobody reads a difference of this size. */
const MOST_PAIRS = 1_000_000;

/** The smallest set of parts to add and remove, found with the longest common subsequence. */
export function comparePieces(before: string, after: string): Piece[] {
  const a = split(before);
  const b = split(after);
  if (a.length * b.length > MOST_PAIRS) {
    return [
      { text: before, state: 'removed' },
      { text: after, state: 'added' },
    ];
  }
  const common = Array.from({ length: a.length + 1 }, () => new Array<number>(b.length + 1).fill(0));
  const at = (i: number, j: number) => common[i]?.[j] ?? 0;
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = b.length - 1; j >= 0; j--) {
      const row = common[i];
      if (row) row[j] = a[i] === b[j] ? at(i + 1, j + 1) + 1 : Math.max(at(i + 1, j), at(i, j + 1));
    }
  }
  const parts: Piece[] = [];
  let i = 0;
  let j = 0;
  while (i < a.length || j < b.length) {
    const [old, now] = [a[i], b[j]];
    if (old !== undefined && old === now) {
      parts.push({ text: old, state: 'same' });
      i++;
      j++;
    } else if (now === undefined || (old !== undefined && at(i + 1, j) >= at(i, j + 1))) {
      parts.push({ text: old ?? '', state: 'removed' });
      i++;
    } else {
      parts.push({ text: now, state: 'added' });
      j++;
    }
  }
  return quiet(parts);
}

const split = (text: string) => text.match(/[()]|[^\s()]+/g) ?? [];
const isParenthesis = ({ text }: Piece) => text === '(' || text === ')';

/**
 * Joins neighbours. If one of the versions has no parentheses, those of the other only follow from another change and are
 * not worth showing: they are written as they are in the new version. If both have some, other parts belong together
 * now, and that can open access to somebody. If nothing else differs, they are the change.
 */
function quiet(parts: Piece[]): Piece[] {
  const only = parts.every((part) => part.state === 'same' || isParenthesis(part));
  const has = (state: Piece['state']) => parts.some((part) => isParenthesis(part) && part.state !== state);
  const regrouped = has('added') && has('removed');
  const shown =
    only || regrouped
      ? parts
      : parts
          .filter((part) => !(isParenthesis(part) && part.state === 'removed'))
          .map((part) => (isParenthesis(part) ? { ...part, state: 'same' as const } : part));
  const joined: Piece[] = [];
  for (const part of shown) {
    const last = joined.at(-1);
    if (last?.state === part.state) {
      const tight = last.text.endsWith('(') || part.text === ')';
      last.text += tight ? part.text : ` ${part.text}`;
    } else joined.push({ ...part });
  }
  return joined;
}

/** How many separate parts a new version adds and removes. A new type or member is one part. */
export function countChanges(types: TypeChange[]): { added: number; removed: number } {
  const count = (state: 'added' | 'removed') =>
    types.reduce((sum, type) => {
      if (type.state === state) return sum + 1;
      if (type.state !== 'same') return sum;
      return type.members.reduce((inner, member) => {
        if (member.state === state) return inner + 1;
        return member.state === 'changed'
          ? inner + member.pieces.filter((piece) => piece.state === state).length
          : inner;
      }, sum);
    }, 0);
  return { added: count('added'), removed: count('removed') };
}
