import { useEffect, useRef, useState } from 'react';
import type { Schemas } from '../api/client';
import { type Consistency, useCheck, useNeighbours } from '../api/queries';
import { objectText, parseObject } from '../model/names';
import { findMember, type Type } from '../model/schema';
import { Fact } from '../ui/Fact';
import { Copy } from '../ui/Copy';
import { Mark } from '../ui/Mark';
import { useNarrow } from '../ui/useMedia';
import { askedOf, withoutMatch } from './explanation';
import { Neighbours, neighboursOf } from './Neighbours';
import { answered, freshness, type Outcome, unanswered } from './outcome';
import { Path } from './Path';
import { fold, isLong } from './picture';
import type { Question } from './words';
import './Answer.css';

interface Props {
  question: Question;
  consistency: Consistency;
  /** How often the button was pressed. The first question may come from an address. */
  asked: number;
  schema: { types: Type[]; version: number };
  onAsk: (subject: string) => void;
  onSettled: () => void;
}

/** The answer to one question, the way that leads to it, and the state that it is about. */
export function Answer({ question, consistency, asked, schema, onAsk, onSettled }: Props) {
  const { data, error, refetch, isFetching } = useCheck(question, consistency, asked);
  const heading = useRef<HTMLHeadingElement>(null);
  const kind =
    findMember(schema.types, parseObject(question.resource).type, question.permission)?.kind ?? 'permission';
  const outcome = isFetching
    ? null
    : data
      ? answered(data, question, kind)
      : error
        ? unanswered(error, question)
        : null;

  // Whoever asked is taken to the answer. An answer that comes with the page leaves the focus alone.
  useEffect(() => {
    if (asked > 0) heading.current?.focus({ preventScroll: true });
  }, [asked]);

  return (
    <>
      <div role="status" className={outcome ? `answer ${outcome.mark}` : 'answer'}>
        <h1 ref={heading} tabIndex={-1}>
          {outcome ? <Mark kind={outcome.mark} size={48} /> : <span className="answer-waiting" />}
          {outcome?.title ?? 'Checking'}
        </h1>
        <p className="lead">{outcome?.text ?? 'Asking the service.'}</p>
      </div>
      {outcome?.retry && (
        <button type="button" className="button answer-retry" onClick={() => void refetch()}>
          Ask again
        </button>
      )}
      {outcome && (
        <Reasons
          outcome={outcome}
          data={data}
          question={question}
          consistency={consistency}
          schema={schema}
          onAsk={onAsk}
          onSettled={onSettled}
        />
      )}
    </>
  );
}

interface ReasonsProps extends Omit<Props, 'asked'> {
  outcome: Outcome;
  data: Schemas['CheckResponse'] | undefined;
}

function Reasons({ outcome, data, question, consistency, schema, onAsk, onSettled }: ReasonsProps) {
  const narrow = useNarrow();
  const [unfolded, setUnfolded] = useState(false);
  const [near, setNear] = useState(!narrow);
  const [details, setDetails] = useState(false);
  const { picture, reading } = outcome;

  const subject = parseObject(question.subject);
  const long = picture?.ways.some(isLong) ?? false;
  const objects = (picture?.ways ?? []).flatMap((plots) =>
    fold(plots).flatMap(({ object }) =>
      object && objectText(object) !== objectText(subject) ? [object] : [],
    ),
  );
  const places = [...new Map(objects.map((object) => [objectText(object), object])).values()];
  // Without an answer there is no way that somebody could be next to.
  const wantsNear = reading !== null && !unfolded;
  const pages = useNeighbours(places, wantsNear && near);
  const loading = wantsNear && near && pages.some(({ isLoading }) => isLoading);

  const used = relationshipsOf(reading);
  const onWay = new Set(used);
  const asked = data ? askedOf(data.explanation) : new Map<string, string>();
  const neighbours = new Map(
    places.map((object, index) => [objectText(object), neighboursOf(pages[index]?.data, subject, onWay)]),
  );
  const others = new Set(
    [...neighbours.values()].flatMap((all) =>
      all.filter((one) => one.subjectRelation === null).map((one) => objectText(one.subject)),
    ),
  ).size;
  const more = pages.some((page) => page.data?.nextCursor);

  // The picture comes in one piece, so nothing moves while its parts arrive.
  useEffect(() => {
    if (!loading) onSettled();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- only the moment counts
  }, [loading]);
  if (loading) return null;

  return (
    <>
      {picture && (
        <section className="panel way" aria-label="Path">
          <div className="bar">
            <h2>{picture.title}</h2>
            <div className="way-actions">
              {long && unfolded && (
                <button
                  type="button"
                  className="link"
                  onClick={() => {
                    setUnfolded(false);
                  }}
                >
                  Fold the middle
                </button>
              )}
              {wantsNear && (!near || neighbours.size > 0) && (
                <button
                  type="button"
                  className="link"
                  aria-expanded={near}
                  onClick={() => {
                    setNear(!near);
                  }}
                >
                  {near && others > 0 && !more
                    ? `Hide ${others} other subject${others === 1 ? '' : 's'}`
                    : `${near ? 'Hide' : 'Show'} other subjects`}
                </button>
              )}
            </div>
          </div>
          {picture.ways.map((plots, index) => (
            <div key={index}>
              {picture.ways.length > 1 && (
                <p className="muted way-part">
                  {index + 1} of {picture.ways.length} ways that are needed together
                </p>
              )}
              <Path
                plots={plots}
                unfolded={unfolded}
                onUnfold={() => {
                  setUnfolded(true);
                }}
                below={(object) =>
                  wantsNear && near ? (
                    <Neighbours
                      relationships={neighbours.get(objectText(object)) ?? []}
                      asked={asked.get(objectText(object))}
                      schema={schema}
                      onAsk={onAsk}
                    />
                  ) : null
                }
              />
            </div>
          ))}
          {data?.explanation.complete === false && (
            <p className="muted way-part">
              The service shortened this explanation, so parts of it are missing.
            </p>
          )}
        </section>
      )}
      {data && (
        <>
          <div className="facts">
            <span>
              Read at revision <b>{data.revision}</b>
            </span>
            <span className="muted">{freshness(consistency)}</span>
            {outcome.length !== '' && <span className="muted">{outcome.length}</span>}
            <button
              type="button"
              className="link"
              aria-expanded={details}
              onClick={() => {
                setDetails(!details);
              }}
            >
              {details ? 'Hide details' : 'Show details'}
            </button>
          </div>
          {details && (
            <div className="details">
              <Sets title="Relationships that decided" texts={used} />
              <Sets title="Checked without a match" texts={withoutMatch(data.explanation)} />
              <div className="details-token">
                <h3>Token of this state</h3>
                <p className="mono">{data.token}</p>
                <Copy text={data.token} what="the token" />
              </div>
            </div>
          )}
        </>
      )}
    </>
  );
}

function Sets({ title, texts }: { title: string; texts: string[] }) {
  if (texts.length === 0) return null;
  return (
    <div>
      <h3>{title}</h3>
      <ul className="mono">
        {texts.map((text) => (
          <li key={text}>
            <Fact text={text} />
          </li>
        ))}
      </ul>
    </div>
  );
}

function relationshipsOf(reading: Outcome['reading']): string[] {
  const ways =
    reading?.kind === 'allowed'
      ? reading.ways
      : reading?.kind === 'excluded'
        ? [reading.first, ...reading.others].map(({ way }) => way)
        : [];
  return [...new Set(ways.flatMap(({ steps }) => steps.map(({ text }) => text)))];
}
