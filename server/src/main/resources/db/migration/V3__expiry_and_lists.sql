-- From this moment on the relationship counts as deleted, even before its row is marked (docs/adr/0008).
alter table relationship add column expires_at timestamptz not null default 'infinity';

create index relationship_expires on relationship (tenant_id, expires_at)
    where deleted_revision = 9223372036854775807 and expires_at <> 'infinity';
-- From a subject to the sets that name it, for lists.
create index relationship_by_subject on relationship
    (tenant_id, subject_type, subject_id, subject_relation, object_type, relation, object_id, deleted_revision);
