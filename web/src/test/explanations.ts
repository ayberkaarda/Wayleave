import type { Schemas } from '../api/client';
import type { Explanation } from '../checks/explanation';

/** One part of an explanation as the service writes it, with the usual values left out. */
export function part(question: string, allowed: boolean, more: Partial<Explanation> = {}): Explanation {
  return { question, rule: '', allowed, path: [], because: [], complete: true, ...more };
}

const VIEW = '(viewer + editor + owner + parent->view) - blocked';

/** user:mira views document:roadmap through group:eng, folder:company and folder:launch. */
export const allowed = part('document:roadmap#view', true, {
  rule: VIEW,
  because: [
    part('viewer + editor + owner + parent->view', true, {
      because: [
        part('document:roadmap#parent->view', true, {
          path: ['document:roadmap#parent@folder:launch'],
          because: [
            part('folder:launch#view', true, {
              rule: 'viewer + owner + parent->view',
              because: [
                part('folder:launch#parent->view', true, {
                  path: ['folder:launch#parent@folder:company'],
                  because: [
                    part('folder:company#view', true, {
                      rule: 'viewer + owner + parent->view',
                      because: [
                        part('folder:company#viewer', true, {
                          path: ['folder:company#viewer@group:eng#member', 'group:eng#member@user:mira'],
                        }),
                      ],
                    }),
                  ],
                }),
              ],
            }),
          ],
        }),
      ],
    }),
    part('document:roadmap#blocked', false),
  ],
});

/** user:teo is blocked on the document itself. */
export const blockedHere = part('document:roadmap#view', false, {
  rule: VIEW,
  because: [part('document:roadmap#blocked', true, { path: ['document:roadmap#blocked@user:teo'] })],
});

/** user:kit is blocked on the folder, in a schema where folders look at that. */
export const blockedAbove = part('document:roadmap#view', false, {
  rule: VIEW,
  because: [
    part('viewer + editor + owner + parent->view', false, {
      because: [
        part('document:roadmap#viewer', false),
        part('document:roadmap#parent->view', false, {
          because: [
            part('folder:launch#view', false, {
              rule: '(viewer + owner + parent->view) - blocked',
              because: [part('folder:launch#blocked', true, { path: ['folder:launch#blocked@user:kit'] })],
            }),
          ],
        }),
      ],
    }),
  ],
});

/** Nothing leads user:noor to edit. */
export const noMatch = part('document:roadmap#edit', false, {
  rule: '(editor + owner) - blocked',
  because: [
    part('editor + owner', false, {
      because: [part('document:roadmap#editor', false), part('document:roadmap#owner', false)],
    }),
  ],
});

/** A result in a preview. */
export const outcome = (
  answer: Schemas['Outcome']['answer'],
  explanation: Explanation | null = null,
): Schemas['Outcome'] => ({ answer, problem: null, explanation });
