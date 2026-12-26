import { describe, expect, it } from 'vitest';
import { allowed, blockedAbove, blockedHere, noMatch, part } from '../test/explanations';
import { read, rulesOf, withoutMatch } from './explanation';

const texts = (steps: { text: string }[]) => steps.map(({ text }) => text);

describe('an explanation', () => {
  it('gives the way from the subject to the resource', () => {
    const reading = read(allowed, 'user:mira');
    expect(reading).toMatchObject({ kind: 'allowed', notExcluded: ['document:roadmap#blocked'] });
    if (reading.kind !== 'allowed') return;
    expect(reading.ways).toHaveLength(1);
    expect(reading.ways[0]?.whole).toBe(true);
    expect(texts(reading.ways[0]?.steps ?? [])).toEqual([
      'group:eng#member@user:mira',
      'folder:company#viewer@group:eng#member',
      'folder:launch#parent@folder:company',
      'document:roadmap#parent@folder:launch',
    ]);
  });

  it('says that a way is not whole if the service left out a part', () => {
    const cut = part('document:roadmap#view', true, {
      complete: false,
      path: ['document:roadmap#parent@folder:launch'],
    });
    expect(read(cut, 'user:mira')).toMatchObject({ kind: 'allowed', ways: [{ whole: false }] });
  });

  it('gives a way for each part that a rule needs', () => {
    const both = part('document:roadmap#sign', true, {
      rule: 'editor & owner',
      because: [
        part('document:roadmap#editor', true, { path: ['document:roadmap#editor@user:mira'] }),
        part('document:roadmap#owner', true, { path: ['document:roadmap#owner@user:mira'] }),
      ],
    });
    expect(read(both, 'user:mira')).toMatchObject({ kind: 'allowed', ways: [{}, {}] });
  });

  it('finds a block on the resource itself', () => {
    expect(read(blockedHere, 'user:teo')).toMatchObject({
      kind: 'excluded',
      first: { set: 'document:roadmap#blocked', relation: 'blocked', onward: [] },
    });
  });

  it('finds a block further up and what comes after it', () => {
    expect(read(blockedAbove, 'user:kit')).toMatchObject({
      kind: 'excluded',
      first: {
        object: { type: 'folder', id: 'launch' },
        onward: [{ object: { type: 'document', id: 'roadmap' }, relation: 'parent' }],
      },
    });
  });

  it('tells "no match" from "blocked", and which part of an "&" is missing', () => {
    expect(read(noMatch, 'user:noor')).toEqual({ kind: 'no-match', needsAll: null });
    const half = part('document:roadmap#sign', false, {
      rule: 'editor & owner',
      because: [part('document:roadmap#owner', false)],
    });
    expect(read(half, 'user:mira')).toEqual({ kind: 'no-match', needsAll: 'document:roadmap#owner' });
  });

  it('names the sets without a match and the rules that took part', () => {
    expect(withoutMatch(noMatch)).toEqual(['document:roadmap#editor', 'document:roadmap#owner']);
    expect(rulesOf(allowed)).toEqual(['document.view', 'folder.view']);
  });
});
