import { useState } from 'react';
import { answer, AnswerLost, Refused, type Schemas } from '../api/client';
import { useRefresh } from '../api/queries';
import { useConsole } from '../app/console';

type Change = Schemas['Change'];

export type WriteState =
  | { name: 'ready' }
  | { name: 'busy' }
  | { name: 'refused'; reason: string }
  /** No answer arrived, so the change may have happened. */
  | { name: 'unknown' };

/** Sends one change and keeps its token, so a check can ask for a state that contains it. */
export function useWrite(onDone: (revision: number) => void) {
  const { api, setLastWrite } = useConsole();
  const refresh = useRefresh();
  const [state, setState] = useState<WriteState>({ name: 'ready' });

  const write = async (change: Change) => {
    setState({ name: 'busy' });
    try {
      const written = await answer(api.POST('/v1/relationships/write', { body: { changes: [change] } }));
      setLastWrite(written);
      refresh();
      onDone(written.revision);
    } catch (error) {
      if (error instanceof Refused) setState({ name: 'refused', reason: error.message });
      else if (error instanceof AnswerLost) {
        setState({ name: 'unknown' });
        refresh();
      } else throw error;
    }
  };
  return {
    state,
    write,
    reset: () => {
      setState({ name: 'ready' });
    },
  };
}
