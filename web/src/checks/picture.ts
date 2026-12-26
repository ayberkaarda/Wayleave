import { objectText, type ObjectRef } from '../model/names';
import type { Exclusion, Way } from './explanation';

/** What a plot looks like: on the way, not reached, or a stand-in for several that are folded away. */
export type Look = 'on' | 'open' | 'seen' | 'fold';

/** What leads from a plot to the next one. */
export type Link =
  { kind: 'lane' | 'halt'; label: string } | { kind: 'dash'; label: string } | { kind: 'gap'; label: string };

export interface Plot {
  look: Look;
  /** Null for a folded part. */
  object: ObjectRef | null;
  /** How many are folded away, and the word for them. */
  folded?: string;
  link: Link | null;
}

const plot = (object: ObjectRef, look: Look, link: Link | null = null): Plot => ({ look, object, link });

/** The way of a "yes". A part that the service left out is a gap and never a lane. */
export function drawWay({ steps, whole }: Way, subject: ObjectRef, resource: ObjectRef): Plot[] {
  const plots = steps.map((step) => plot(step.subject, 'on', { kind: 'lane', label: `${step.relation} of` }));
  plots.push(plot(resource, 'on'));
  return whole ? plots : [plot(subject, 'open', { kind: 'gap', label: 'more, not shown' }), ...plots];
}

/** The way of somebody who is taken out: it ends before the object that excludes them. */
export function drawExclusion({ way, object, relation, onward }: Exclusion, subject: ObjectRef): Plot[] {
  const plots = drawWay(way, subject, object);
  const last = plots.at(-1);
  const before = plots.at(-2);
  if (last && before) {
    last.look = 'open';
    before.link = { kind: 'halt', label: `${relation} on` };
    if (onward.length > 0) last.link = dashTo(onward[0]?.relation ?? null);
  }
  onward.forEach((one, index) => {
    const next = onward[index + 1];
    plots.push(plot(one.object, 'open', next ? dashTo(next.relation) : null));
  });
  return plots;
}

const dashTo = (relation: string | null): Link => ({
  kind: 'dash',
  label: relation === null ? 'leads to' : `${relation} of`,
});

/** Nothing connects the two, or nobody knows. The word in the gap says which. */
export function drawGap(subject: ObjectRef, resource: ObjectRef, label: string, look: Look = 'open'): Plot[] {
  return [plot(subject, 'open', { kind: 'gap', label }), plot(resource, look)];
}

const LONGEST = 6;
export const isLong = (plots: Plot[]) => plots.length > LONGEST;

/** Keeps both ends of a long way and folds what is between them, so the subject and the resource stay in sight. */
export function fold(plots: Plot[]): Plot[] {
  if (!isLong(plots)) return plots;
  const hidden = plots.slice(2, -2);
  // Where the way stops must stay in sight.
  const stop = hidden.findIndex(({ link }) => link?.kind === 'halt');
  if (stop >= 0) return plots;
  const types = new Set(hidden.map(({ object }) => object?.type));
  const [type] = types;
  return [
    ...plots.slice(0, 2),
    {
      look: 'fold',
      object: null,
      folded: `${hidden.length} ${types.size === 1 && type ? `${type}s` : 'steps'}`,
      link: hidden.at(-1)?.link ?? null,
    },
    ...plots.slice(-2),
  ];
}

export const keyOf = ({ object }: Plot, index: number) =>
  object ? `${objectText(object)} ${index}` : 'fold';
