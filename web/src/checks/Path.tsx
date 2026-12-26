import type { ReactNode } from 'react';
import type { ObjectRef } from '../model/names';
import { Mark } from '../ui/Mark';
import { useMedia } from '../ui/useMedia';
import { fold, isLong, keyOf, type Link, type Plot } from './picture';
import './Path.css';

interface Props {
  plots: Plot[];
  unfolded: boolean;
  onUnfold: () => void;
  /** What else is known about an object, below its plot. */
  below?: (object: ObjectRef) => ReactNode;
}

/** The way from the subject to the resource: objects as plots, and the relationships between them as one lane. */
export function Path({ plots, unfolded, onUnfold, below }: Props) {
  const narrow = useMedia('(max-width: 71.24rem)');
  const shown = unfolded ? plots : fold(plots);
  const down = narrow || isLong(shown);
  return (
    <ol className={['path', down ? 'down' : 'level', shown.length > 5 ? 'dense' : ''].join(' ').trim()}>
      {shown.map((plot, index) => (
        <li key={keyOf(plot, index)} className={plot.link ? 'step' : 'step last'}>
          <div className={`plot ${plot.look}`}>
            {plot.object ? (
              <>
                <span>{plot.object.type}</span>
                <b>{plot.object.id}</b>
              </>
            ) : (
              <>
                <b>{plot.folded}</b>
                <button type="button" className="link" onClick={onUnfold}>
                  Show them
                </button>
              </>
            )}
          </div>
          {plot.link && <Lane link={plot.link} />}
          {plot.object && below?.(plot.object)}
        </li>
      ))}
    </ol>
  );
}

function Lane({ link: { kind, label } }: { link: Link }) {
  if (kind === 'gap') return <p className="lane-label gap">{label}</p>;
  return (
    <>
      <div className={`lane ${kind}`} aria-hidden="true" />
      {kind === 'halt' && (
        <div className="lane-stop">
          <Mark kind="deny" size={24} />
        </div>
      )}
      <p className="lane-label">{label}</p>
      {kind === 'halt' && <p className="lane-end">stops here</p>}
    </>
  );
}
