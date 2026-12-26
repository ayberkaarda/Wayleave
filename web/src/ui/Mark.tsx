import './Mark.css';

/** An answer, or the lack of one. "none" is an error and never looks like an answer. */
export type MarkKind = 'allow' | 'deny' | 'none';

const SHAPES = {
  allow: 'M6.6 12.4L10.4 16.2L17.4 8.4',
  deny: 'M8 8L16 16M16 8L8 16',
  none: 'M12 6.6V13.2M12 16.4V17',
};
const WORDS = { allow: 'Allow', deny: 'Deny', none: 'No answer' };

interface Props {
  kind: MarkKind;
  size: number;
  /** Only the sign, for results that did not change. */
  plain?: boolean;
}

export function Mark({ kind, size, plain = false }: Props) {
  return (
    <svg
      className={`mark ${kind}${plain ? ' plain' : ''}`}
      aria-hidden="true"
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      strokeWidth="2.4"
    >
      {!plain &&
        (kind === 'none' ? (
          <path className="mark-ground" d="M7.4 1H16.6L23 7.4V16.6L16.6 23H7.4L1 16.6V7.4Z" />
        ) : (
          <circle className="mark-ground" cx="12" cy="12" r="12" />
        ))}
      <path className="mark-sign" d={SHAPES[kind]} />
    </svg>
  );
}

/** A result in a line of text or a table: shape, word and colour together. */
export function Result({ kind }: { kind: MarkKind }) {
  return (
    <span className={`result ${kind}`}>
      <Mark kind={kind} size={20} />
      <span>{WORDS[kind]}</span>
    </span>
  );
}

export const resultWord = (kind: MarkKind) => WORDS[kind];
