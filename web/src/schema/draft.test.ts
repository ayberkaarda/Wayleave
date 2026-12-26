import { describe, expect, it } from 'vitest';
import { SAMPLE_CHECKS } from '../app/sample';
import { loadDraft, readSamples, saveDraft, writeSamples } from './draft';

describe('a draft', () => {
  it('stays in the browser, for each tenant alone', () => {
    saveDraft('lantern', { source: 'type user {}', samples: SAMPLE_CHECKS });
    expect(loadDraft('lantern').samples).toHaveLength(24);
    expect(loadDraft('other')).toEqual({ source: null, samples: [] });
  });

  it('is empty if the browser kept something unreadable', () => {
    localStorage.setItem('wayleave.draft.lantern', '{');
    expect(loadDraft('lantern')).toEqual({ source: null, samples: [] });
  });
});

describe('sample checks', () => {
  it('are written and read as one line each', () => {
    expect(readSamples(writeSamples(SAMPLE_CHECKS)).samples).toEqual(SAMPLE_CHECKS);
  });

  it('may have empty lines and repeat themselves', () => {
    const { samples, mistake } = readSamples('\n user:a  view document:b \nuser:a view document:b\n');
    expect(mistake).toBe('');
    expect(samples).toEqual([{ subject: 'user:a', permission: 'view', resource: 'document:b' }]);
  });

  it.each([
    'user:a view',
    'user:a view document:b now',
    'a view document:b',
    'user:a view document:b#viewer',
  ])('names the line that is not a check: %s', (line) => {
    expect(readSamples(`user:a view document:b\n${line}`).mistake).toMatch(/^Line 2:/);
  });

  it('are at most 50', () => {
    const lines = (number: number) =>
      Array.from({ length: number }, (_, index) => `user:u${index} view document:b`).join('\n');
    expect(readSamples(lines(50)).samples).toHaveLength(50);
    expect(readSamples(lines(51))).toEqual({
      samples: [],
      mistake: 'These are 51 checks. A preview takes at most 50.',
    });
  });
});
