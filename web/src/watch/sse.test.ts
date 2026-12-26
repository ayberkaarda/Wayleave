import { describe, expect, it } from 'vitest';
import { createParser } from './sse';

const EVENTS =
  'event:write\nid:t1\ndata:{"a":1}\n\n:still here\n\nevent: position\nid: t2\ndata: one\ndata: two\n\n';
const EXPECTED = [
  { name: 'write', id: 't1', data: '{"a":1}' },
  { name: 'position', id: 't2', data: 'one\ntwo' },
];

describe('server-sent events', () => {
  it('are read whole', () => {
    expect(createParser()(EVENTS)).toEqual(EXPECTED);
  });

  it.each(['\n', '\r\n', '\r'])('are read in single characters, with %j at the end of lines', (end) => {
    const parse = createParser();
    const text = EVENTS.replaceAll('\n', end) + (end === '\r' ? ':' : '');
    expect(text.split('').flatMap((character) => parse(character))).toEqual(EXPECTED);
  });

  it('are not given out before they are complete', () => {
    const parse = createParser();
    expect(parse('data: half')).toEqual([]);
    expect(parse('\n')).toEqual([]);
    expect(parse('\n')).toHaveLength(1);
  });
});
