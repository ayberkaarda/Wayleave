import { AnswerLost, Refused, type Schemas } from '../api/client';
import type { Consistency } from '../api/queries';
import { parseObject } from '../model/names';
import { type Member } from '../model/schema';
import type { MarkKind } from '../ui/Mark';
import { type Reading, read } from './explanation';
import { drawExclusion, drawGap, drawWay, type Plot } from './picture';
import { count, type Question, sentence } from './words';

/** What the page says after a check. An error is never worded or drawn like an answer. */
export interface Outcome {
  mark: MarkKind;
  title: 'Allowed' | 'Denied' | 'No answer';
  text: string;
  /** Null if there is nothing to draw. */
  picture: { title: string; ways: Plot[][] } | null;
  reading: Reading | null;
  /** How far the way is, in words. */
  length: string;
  /** Whether the same question can get an answer later. */
  retry: boolean;
}

export function answered(
  { allowed, explanation }: Schemas['CheckResponse'],
  question: Question,
  kind: Member['kind'],
): Outcome {
  const reading = read(explanation, question.subject);
  const subject = parseObject(question.subject);
  const resource = parseObject(question.resource);
  const text = sentence(reading, question, kind);
  const common = { mark: allowed ? ('allow' as const) : ('deny' as const), text, reading, retry: false };
  switch (reading.kind) {
    case 'allowed': {
      const steps = Math.max(...reading.ways.map((way) => way.steps.length));
      const whole = reading.ways.every((way) => way.whole);
      return {
        ...common,
        title: 'Allowed',
        picture:
          steps === 0 && whole
            ? null
            : {
                title: `How ${subject.id} reaches ${resource.id}`,
                ways: reading.ways.map((way) => drawWay(way, subject, resource)),
              },
        length: whole ? `${count(steps, 'relationship')} deep` : '',
      };
    }
    case 'excluded':
      return {
        ...common,
        title: 'Denied',
        picture: {
          title: 'Where the way is blocked',
          ways: reading.first.ways.map((way) => drawExclusion({ ...reading.first, way }, subject)),
        },
        length: '',
      };
    case 'no-match':
      return {
        ...common,
        title: 'Denied',
        picture: {
          title:
            reading.needsAll === null
              ? `No way from ${subject.id} to ${resource.id}`
              : `What ${subject.id} has is not enough`,
          ways: [
            drawGap(subject, resource, reading.needsAll === null ? 'no relationship' : 'a part is missing'),
          ],
        },
        length: '',
      };
  }
}

export function unanswered(error: unknown, question: Question): Outcome {
  const nothing = {
    mark: 'none' as const,
    title: 'No answer' as const,
    reading: null,
    length: '',
    retry: false,
  };
  if (error instanceof Refused && error.code === 'limit_exceeded') {
    return {
      ...nothing,
      text: `The check did not reach an answer. ${error.message} Going past a limit is an error, so nothing was allowed.`,
      picture: {
        title: 'The check stopped on the way',
        ways: [drawGap(parseObject(question.subject), parseObject(question.resource), 'not known', 'seen')],
      },
    };
  }
  const why =
    error instanceof Refused
      ? `The service could not take this question. ${error.message}`
      : error instanceof AnswerLost
        ? 'The service did not answer, so nobody knows.'
        : 'Something went wrong in the console, so nobody knows.';
  // A question that does not fit the schema stays wrong until somebody changes it.
  const retry = !(error instanceof Refused) || error.status >= 500 || error.status === 429;
  return { ...nothing, text: `${why} Nothing was allowed.`, picture: null, retry };
}

export function freshness({ mode }: Consistency): string {
  switch (mode) {
    case 'FULL':
      return 'Fully consistent: the latest state when the check ran';
    case 'AT_LEAST':
      return 'At least as fresh as your token';
    case 'MINIMIZE_LATENCY':
      return 'Minimize latency: may be a few seconds old';
  }
}
