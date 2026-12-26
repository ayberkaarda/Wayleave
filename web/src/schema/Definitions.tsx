import type { MemberChange, TypeChange } from '../model/schema';
import { Rule } from '../ui/Rule';
import { Pieces } from './Pieces';
import './Definitions.css';

/** All types of a schema, side by side. With two versions, it shows what the new one adds and removes. */
export function Definitions({ types }: { types: TypeChange[] }) {
  return (
    <div className="definitions">
      {types.map((type) => (
        <section key={`${type.name} ${type.state}`}>
          <h3>
            {type.state === 'added' ? (
              <ins>{type.name}</ins>
            ) : type.state === 'removed' ? (
              <del>{type.name}</del>
            ) : (
              type.name
            )}
          </h3>
          <ul className="mono">
            {type.members.length === 0 && <li className="muted">No relations</li>}
            {type.members.map((member) => (
              <li key={`${member.name} ${member.state}`}>
                <Definition member={member} plain={type.state !== 'same'} />
              </li>
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}

/** In a type that is new or gone as a whole, marking each line again would only be noise. */
function Definition({
  member: { name, kind, state, pieces },
  plain,
}: {
  member: MemberChange;
  plain: boolean;
}) {
  const start = kind === 'relation' ? `${name}: ` : `${name} = `;
  const text = pieces.map((piece) => piece.text).join(' ');
  if (state === 'changed') {
    return (
      <>
        {start}
        <Pieces pieces={pieces} />
      </>
    );
  }
  const rule = <Rule text={`${start}${text}`} />;
  if (plain || state === 'same') return rule;
  return state === 'added' ? <ins>{rule}</ins> : <del>{rule}</del>;
}
