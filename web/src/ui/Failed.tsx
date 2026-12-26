import { AnswerLost, Refused } from '../api/client';
import { Message } from './Message';

interface Props {
  error: unknown;
  /** What was asked for, for example "The relationships". */
  what: string;
  retry: () => unknown;
}

/** Why something could not be read. It never looks like an empty list. */
export function Failed({ error, what, retry }: Props) {
  return (
    <Message title={`${what} could not be read`}>
      <p>{reason(error)}</p>
      <button type="button" className="button" onClick={() => void retry()}>
        Try again
      </button>
    </Message>
  );
}

export function reason(error: unknown): string {
  if (error instanceof AnswerLost) return 'The service did not answer.';
  if (error instanceof Refused) return error.message;
  return 'Something went wrong in the console.';
}
