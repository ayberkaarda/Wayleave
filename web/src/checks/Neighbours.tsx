import type { Schemas } from '../api/client';
import { objectText, type ObjectRef, parseRelationship, type Relationship } from '../model/names';
import { type Type, usedBy } from '../model/schema';

interface Props {
  relationships: Relationship[];
  /** What the check asked about this object, if a rule was involved. */
  asked: string | undefined;
  schema: { types: Type[]; version: number };
  onAsk: (subject: string) => void;
}

const SHOWN = 4;

/** Subjects next to the way: they are related to an object on it, and each leads to a check of its own. */
export function Neighbours({ relationships, asked, schema, onAsk }: Props) {
  if (relationships.length === 0) return null;
  const relations = [...new Set(relationships.map(({ relation }) => relation))];
  const used = asked && relationships[0] ? usedBy(schema.types, relationships[0].resource.type, asked) : null;
  return (
    <div className="near">
      {relations.map((relation) => {
        const all = relationships.filter((one) => one.relation === relation);
        const shown = all.length > SHOWN ? all.slice(0, SHOWN - 1) : all;
        return (
          <div key={relation} className="near-group">
            <span className="muted">{relation}</span>
            <span className="near-names">
              {shown.map((one) =>
                one.subjectRelation === null ? (
                  <button
                    key={one.text}
                    type="button"
                    className="link light anywhere"
                    aria-label={`Check ${objectText(one.subject)}`}
                    onClick={() => {
                      onAsk(objectText(one.subject));
                    }}
                  >
                    {one.subject.id}
                  </button>
                ) : (
                  <span key={one.text} className="anywhere">
                    {one.subjectRelation === 'member'
                      ? `all of ${one.subject.id}`
                      : `${one.subject.id}#${one.subjectRelation}`}
                  </span>
                ),
              )}
              {all.length > shown.length && <span>and {all.length - shown.length} more</span>}
            </span>
            {used && !used.has(relation) && (
              <span className="near-note small muted">
                Not used by {asked} in version {schema.version}
              </span>
            )}
          </div>
        );
      })}
    </div>
  );
}

/** Leaves out what the way itself consists of, and links between objects, such as the parent of a folder. */
export function neighboursOf(
  page: Schemas['RelationshipPage'] | undefined,
  subject: ObjectRef,
  onWay: Set<string>,
): Relationship[] {
  return (page?.items ?? [])
    .map(({ relationship }) => parseRelationship(relationship))
    .filter(
      (one) =>
        !onWay.has(one.text) &&
        (one.subjectRelation !== null || one.subject.type === subject.type) &&
        !(one.subjectRelation === null && objectText(one.subject) === objectText(subject)),
    );
}
