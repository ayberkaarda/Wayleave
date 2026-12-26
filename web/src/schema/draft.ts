import type { Question } from '../checks/words';
import { isObject, isSubject } from '../model/names';

/** A new schema that somebody works on, and the checks to try it with. It lives in this browser and nowhere else. */
export interface Draft {
  source: string | null;
  samples: Question[];
}

export const MOST_SAMPLES = 50;

const place = (tenant: string) => `wayleave.draft.${tenant}`;

export function loadDraft(tenant: string): Draft {
  try {
    const kept = JSON.parse(localStorage.getItem(place(tenant)) ?? '{}') as Partial<Draft>;
    return {
      source: typeof kept.source === 'string' ? kept.source : null,
      samples: Array.isArray(kept.samples) ? kept.samples : [],
    };
  } catch {
    return { source: null, samples: [] };
  }
}

export function saveDraft(tenant: string, draft: Draft) {
  localStorage.setItem(place(tenant), JSON.stringify(draft));
}

export const writeSamples = (samples: Question[]) =>
  samples.map(({ subject, permission, resource }) => `${subject} ${permission} ${resource}`).join('\n');

/** One check in each line: `user:mira view document:roadmap`. */
export function readSamples(text: string): { samples: Question[]; mistake: string } {
  const samples = new Map<string, Question>();
  for (const [index, line] of text.split('\n').entries()) {
    const words = line.trim().split(/\s+/);
    if (words[0] === '') continue;
    const [subject = '', permission = '', resource = '', ...rest] = words;
    const fits =
      rest.length === 0 &&
      isSubject(subject) &&
      /^[a-z][a-z0-9_]{0,63}$/.test(permission) &&
      isObject(resource);
    if (!fits) {
      return {
        samples: [],
        mistake: `Line ${index + 1}: write a check as user:mira view document:roadmap.`,
      };
    }
    samples.set(`${subject} ${permission} ${resource}`, { subject, permission, resource });
  }
  return samples.size > MOST_SAMPLES
    ? { samples: [], mistake: `These are ${samples.size} checks. A preview takes at most ${MOST_SAMPLES}.` }
    : { samples: [...samples.values()], mistake: '' };
}
