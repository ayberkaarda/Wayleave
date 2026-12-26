/** `document:roadmap` */
export interface ObjectRef {
  type: string;
  id: string;
}

/** `document:roadmap#viewer@group:eng#member`, taken apart. */
export interface Relationship {
  text: string;
  resource: ObjectRef;
  relation: string;
  subject: ObjectRef;
  /** Set if the subject is everybody who has this relation to it. */
  subjectRelation: string | null;
}

const NAME = '[a-z][a-z0-9_]{0,63}';
const ID = '[A-Za-z0-9_.+=/|-]{1,256}';
const OBJECT = new RegExp(`^${NAME}:${ID}$`);
const SUBJECT = new RegExp(`^${NAME}:${ID}(#${NAME})?$`);

export const isObject = (text: string) => OBJECT.test(text);
/** An object, or everybody who has a relation to one. */
export const isSubject = (text: string) => SUBJECT.test(text);

export function parseObject(text: string): ObjectRef {
  const colon = text.indexOf(':');
  return colon < 0
    ? { type: '', id: text }
    : { type: text.slice(0, colon), id: text.slice(colon + 1).split('#')[0] ?? '' };
}

/** `folder:launch#view` as its object and what is asked about it. */
export function parseSet(text: string): { object: ObjectRef; name: string } {
  const hash = text.indexOf('#');
  return hash < 0
    ? { object: parseObject(text), name: '' }
    : { object: parseObject(text.slice(0, hash)), name: text.slice(hash + 1) };
}

export function parseRelationship(text: string): Relationship {
  const at = text.indexOf('@');
  const { object, name } = parseSet(at < 0 ? text : text.slice(0, at));
  const subject = parseSet(at < 0 ? '' : text.slice(at + 1));
  return {
    text,
    resource: object,
    relation: name,
    subject: subject.object,
    subjectRelation: subject.name === '' ? null : subject.name,
  };
}

export const objectText = ({ type, id }: ObjectRef) => `${type}:${id}`;
