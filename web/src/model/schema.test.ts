import { describe, expect, it } from 'vitest';
import { SAMPLE_DRAFT } from '../app/sample';
import { SOURCE } from '../test/service';
import { comparePieces, compareSchemas, countChanges, findMember, parseSchema, usedBy } from './schema';

const states = (before: string, after: string) =>
  comparePieces(before, after).map(({ text, state }) => (state === 'same' ? text : `${state}: ${text}`));

describe('a schema', () => {
  it('is read type by type', () => {
    const types = parseSchema(SOURCE);
    expect(types.map(({ name }) => name)).toEqual(['user', 'group', 'folder', 'document']);
    expect(findMember(types, 'document', 'viewer')).toMatchObject({
      kind: 'relation',
      text: 'user | group#member',
    });
  });

  it('may have comments, any spacing, and members that are called like keywords', () => {
    const types = parseSchema(
      'type a{relation relation:a // type b {}\n permission permission=(relation+relation->permission)-relation}',
    );
    expect(types).toHaveLength(1);
    expect(types[0]?.members).toEqual([
      { name: 'relation', kind: 'relation', text: 'a' },
      {
        name: 'permission',
        kind: 'permission',
        text: '(relation + relation->permission) - relation',
      },
    ]);
  });

  it('knows which relations a permission looks at', () => {
    const types = parseSchema(SOURCE);
    expect(usedBy(types, 'folder', 'view').has('blocked')).toBe(false);
    expect(usedBy(types, 'folder', 'edit').has('blocked')).toBe(true);
  });
});

describe('the difference between two versions', () => {
  it('marks what is new and not the parentheses around it', () => {
    expect(states('viewer + owner', '(viewer + owner) - blocked')).toEqual([
      '(viewer + owner)',
      'added: - blocked',
    ]);
    expect(states('(editor + owner) - blocked', '(editor + owner + parent->edit) - blocked')).toEqual([
      '(editor + owner',
      'added: + parent->edit',
      ') - blocked',
    ]);
  });

  it('marks parentheses if nothing else differs, because they change the meaning', () => {
    expect(states('a + (b - c)', '(a + b) - c').some((text) => text.startsWith('added'))).toBe(true);
  });

  it('counts the parts of the sample draft', () => {
    const changes = compareSchemas(parseSchema(SOURCE), parseSchema(SAMPLE_DRAFT));
    expect(countChanges(changes)).toEqual({ added: 2, removed: 0 });
  });

  it('counts a type that is gone as one part', () => {
    const changes = compareSchemas(parseSchema(SOURCE), parseSchema('type user {}'));
    expect(countChanges(changes)).toEqual({ added: 0, removed: 3 });
  });

  it('shows parentheses if other parts belong together now', () => {
    const pieces = comparePieces('(owner + viewer) - blocked', 'owner + (viewer - suspended)');
    const of = (state: string) => pieces.filter((piece) => piece.state === state).map(({ text }) => text);
    expect(of('removed').join(' ')).toContain('(');
    expect(of('added').join(' ')).toContain('(');
  });

  it('does not compare endless rules part by part', () => {
    const long = (name: string) => Array.from({ length: 3_000 }, () => name).join(' | ');
    expect(comparePieces(long('user'), long('group')).map(({ state }) => state)).toEqual([
      'removed',
      'added',
    ]);
  });

  it('ends a comment at every kind of line ending', () => {
    expect(parseSchema('// people\rtype user {}').map(({ name }) => name)).toEqual(['user']);
  });
});
