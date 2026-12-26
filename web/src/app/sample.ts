import type { Question } from '../checks/words';

/** What the console offers for the tenant with sample data, so that trying it needs no preparation. */
export const SAMPLE_QUESTION: Question = {
  subject: 'user:mira',
  permission: 'view',
  resource: 'document:roadmap',
};

/** Blocked people lose what a folder gives them, and owners of a folder can edit the documents inside. */
export const SAMPLE_DRAFT = `type user {}
type group {
  relation member: user | group#member
}
type folder {
  relation parent: folder
  relation owner: user
  relation viewer: user | group#member
  relation blocked: user | group#member
  permission view = (viewer + owner + parent->view) - blocked
  permission edit = (owner + parent->edit) - blocked
}
type document {
  relation parent: folder
  relation owner: user
  relation editor: user | group#member
  relation viewer: user | group#member
  relation blocked: user | group#member
  permission edit = (editor + owner + parent->edit) - blocked
  permission view = (viewer + editor + owner + parent->view) - blocked
}
`;

export const SAMPLE_CHECKS: Question[] = ['mira', 'teo', 'kit', 'ines', 'juno', 'arlo'].flatMap((name) =>
  ['view', 'edit'].flatMap((permission) =>
    ['roadmap', 'pricing'].map((id) => ({ subject: `user:${name}`, permission, resource: `document:${id}` })),
  ),
);
