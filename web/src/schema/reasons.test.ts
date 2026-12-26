import { describe, expect, it } from 'vitest';
import { SAMPLE_DRAFT } from '../app/sample';
import { compareSchemas, parseSchema } from '../model/schema';
import { blockedAbove, outcome, part } from '../test/explanations';
import { SOURCE } from '../test/service';
import { type Compared, reasonsFor } from './reasons';

const types = compareSchemas(parseSchema(SOURCE), parseSchema(SAMPLE_DRAFT));

const compared = (resource: string, more: Partial<Compared> = {}): Compared => ({
  subject: 'user:kit',
  permission: 'view',
  resource,
  before: outcome('ALLOWED'),
  after: outcome('DENIED', blockedAbove),
  changed: true,
  ...more,
});

describe('the reasons for changed results', () => {
  it('are told once for the same cause', () => {
    const reasons = reasonsFor([compared('document:roadmap'), compared('document:pricing')], types, 3);
    expect(reasons).toHaveLength(1);
    expect(reasons[0]).toMatchObject({
      mark: 'deny',
      title: 'user:kit loses view on both documents',
      text: 'user:kit is blocked on folder:launch. Version 3 does not look at that in folder.view.',
      relationships: ['folder:launch#blocked@user:kit'],
    });
    expect(reasons[0]?.rules.map(({ name }) => name)).toEqual(['folder.view']);
  });

  it('say "both" only if there are no others', () => {
    const checks = ['a', 'b', 'c'].map((id) => compared(`document:${id}`, { changed: id !== 'c' }));
    expect(reasonsFor(checks, types, 3)[0]?.title).toBe('user:kit loses view on document:a and document:b');
  });

  it('do not call an error a loss', () => {
    const [reason] = reasonsFor(
      [
        compared('document:roadmap', {
          after: { ...outcome('ERROR'), problem: 'This needs too many sets.' },
        }),
      ],
      types,
      3,
    );
    expect(reason).toMatchObject({
      mark: 'none',
      title: 'user:kit gets no answer for view on document:roadmap',
      text: 'This needs too many sets.',
    });
  });

  it('say where a result came from if nothing leads there any more', () => {
    const [reason] = reasonsFor(
      [
        compared('document:roadmap', {
          before: outcome(
            'ALLOWED',
            part('document:roadmap#view', true, { path: ['document:roadmap#viewer@user:kit'] }),
          ),
          after: outcome('DENIED', part('document:roadmap#view', false)),
        }),
      ],
      types,
      3,
    );
    expect(reason?.text).toBe(
      'In version 3 it came from this: Viewer of roadmap. That does not count any more.',
    );
  });
});
