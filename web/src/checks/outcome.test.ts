import { describe, expect, it } from 'vitest';
import { AnswerLost, Refused } from '../api/client';
import { allowed, blockedAbove, blockedHere, noMatch } from '../test/explanations';
import { answered, unanswered } from './outcome';
import { inShort } from './words';
import { read } from './explanation';

const ask = (subject: string, permission = 'view') => ({ subject, permission, resource: 'document:roadmap' });
const reply = (explanation: typeof allowed) => ({
  allowed: explanation.allowed,
  explanation,
  revision: 21,
  token: 'wt_21',
});

describe('the words of an answer', () => {
  it('say how somebody is allowed', () => {
    const outcome = answered(reply(allowed), ask('user:mira'), 'permission');
    expect(outcome).toMatchObject({ title: 'Allowed', mark: 'allow', length: '4 relationships deep' });
    expect(outcome.text).toBe(
      'user:mira can view document:roadmap through 4 relationships. user:mira is not blocked on document:roadmap.',
    );
  });

  it('say what blocks somebody, and do not claim more', () => {
    expect(answered(reply(blockedHere), ask('user:teo'), 'permission').text).toBe(
      'user:teo is blocked on document:roadmap. That comes before everything that would give view.',
    );
    expect(answered(reply(blockedAbove), ask('user:kit'), 'permission').text).toBe(
      'user:kit is blocked on folder:launch. Nothing else gives view on document:roadmap.',
    );
  });

  it('say that there is no relationship', () => {
    expect(answered(reply(noMatch), ask('user:noor', 'edit'), 'permission')).toMatchObject({
      title: 'Denied',
      mark: 'deny',
      text: 'No relationship gives user:noor edit on document:roadmap.',
    });
  });

  it('are short in a table', () => {
    expect(inShort(read(allowed, 'user:mira'))).toBe('Through eng, company and launch');
    expect(inShort(read(blockedHere, 'user:teo'))).toBe('Blocked on roadmap');
  });
});

describe('no answer', () => {
  const errors = [
    new Refused(422, 'limit_exceeded', 'This needs more than 25 relationships in a row.'),
    new Refused(422, 'not_in_schema', 'The schema has no type planet.'),
    new AnswerLost(),
    new Error('a mistake in the console'),
  ];

  it.each(errors)('never looks like a decision: $message', (error) => {
    const outcome = unanswered(error, ask('user:mira'));
    expect(outcome.title).toBe('No answer');
    expect(outcome.mark).toBe('none');
    expect(outcome.reading).toBeNull();
    expect(outcome.text).toMatch(/nothing was allowed/i);
    expect(outcome.text).not.toMatch(/denied/i);
  });

  it('offers to ask again only if that can help', () => {
    expect(errors.map((error) => unanswered(error, ask('user:mira')).retry)).toEqual([
      false,
      false,
      true,
      true,
    ]);
  });
});
