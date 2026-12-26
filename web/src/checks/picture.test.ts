import { describe, expect, it } from 'vitest';
import { parseObject } from '../model/names';
import { allowed, blockedAbove, part } from '../test/explanations';
import { type Explanation, read } from './explanation';
import { drawExclusion, drawWay, fold, isLong } from './picture';

const roadmap = parseObject('document:roadmap');

function draw(explanation: Explanation, subject: string) {
  const reading = read(explanation, subject);
  if (reading.kind === 'allowed' && reading.ways[0])
    return drawWay(reading.ways[0], parseObject(subject), roadmap);
  if (reading.kind === 'excluded') return drawExclusion(reading.first, parseObject(subject));
  throw new Error('Nothing to draw');
}
const shape = (plots: ReturnType<typeof draw>) =>
  plots.map(({ look, object, folded, link }) => [look, object?.id ?? folded, link?.kind, link?.label]);

/** A document in folders that are inside each other. */
function nested(depth: number): Explanation {
  const path = Array.from({ length: depth }, (_, index) =>
    index === 0 ? 'document:roadmap#parent@folder:f1' : `folder:f${index}#parent@folder:f${index + 1}`,
  );
  return part('document:roadmap#view', true, { path: [...path, `folder:f${depth}#viewer@user:mira`] });
}

describe('the picture', () => {
  it('draws a lane over every relationship of a way', () => {
    expect(shape(draw(allowed, 'user:mira'))).toEqual([
      ['on', 'mira', 'lane', 'member of'],
      ['on', 'eng', 'lane', 'viewer of'],
      ['on', 'company', 'lane', 'parent of'],
      ['on', 'launch', 'lane', 'parent of'],
      ['on', 'roadmap', undefined, undefined],
    ]);
  });

  it('ends the lane at the object that blocks, and never reaches the resource', () => {
    expect(shape(draw(blockedAbove, 'user:kit'))).toEqual([
      ['on', 'kit', 'halt', 'blocked on'],
      ['open', 'launch', 'dash', 'parent of'],
      ['open', 'roadmap', undefined, undefined],
    ]);
  });

  it('leaves a gap where the service left out a part', () => {
    const cut = part('document:roadmap#view', true, { path: ['document:roadmap#parent@folder:launch'] });
    expect(shape(draw(cut, 'user:mira'))[0]).toEqual(['open', 'mira', 'gap', 'more, not shown']);
  });

  it('folds the middle of a long way only', () => {
    const short = draw(nested(4), 'user:mira');
    expect(isLong(short)).toBe(false);
    expect(fold(short)).toBe(short);

    expect(shape(fold(draw(nested(12), 'user:mira')))).toEqual([
      ['on', 'mira', 'lane', 'viewer of'],
      ['on', 'f12', 'lane', 'parent of'],
      ['fold', '10 folders', 'lane', 'parent of'],
      ['on', 'f1', 'lane', 'parent of'],
      ['on', 'roadmap', undefined, undefined],
    ]);
  });
});
