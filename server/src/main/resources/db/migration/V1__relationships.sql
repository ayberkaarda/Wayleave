create table tenant (
    id         bigint generated always as identity primary key,
    name       text        not null unique check (length(name) between 1 and 100),
    -- The last committed revision. A writer keeps this row locked until it commits (docs/adr/0002).
    revision   bigint      not null default 0 check (revision >= 0),
    created_at timestamptz not null default now()
);

create table api_key (
    id         text primary key check (id ~ '^key_[0-9a-f]{16}$'),
    tenant_id  bigint      not null references tenant,
    name       text        not null check (length(name) between 1 and 100),
    role       text        not null check (role in ('READER', 'WRITER', 'ADMIN')),
    hash       bytea       not null unique check (length(hash) = 32),
    created_at timestamptz not null default now(),
    revoked_at timestamptz
);
create index api_key_tenant on api_key (tenant_id);

create table schema_version (
    tenant_id        bigint      not null references tenant,
    version          int         not null check (version > 0),
    source           text        not null check (length(source) <= 65536),
    -- In force from this revision until the next version.
    created_revision bigint      not null,
    created_by       text        not null references api_key,
    created_at       timestamptz not null default now(),
    primary key (tenant_id, version)
);

create table relationship (
    tenant_id        bigint not null references tenant,
    id               bigint generated always as identity,
    object_type      text collate "C" not null,
    object_id        text collate "C" not null,
    relation         text collate "C" not null,
    subject_type     text collate "C" not null,
    subject_id       text collate "C" not null,
    -- Empty if the subject is one object and not a set.
    subject_relation text collate "C" not null,
    created_revision bigint not null,
    -- The state at revision R has the rows with created_revision <= R and no deleted_revision up to R.
    deleted_revision bigint check (deleted_revision > created_revision),
    primary key (tenant_id, id)
);

create unique index relationship_exists_once on relationship
    (tenant_id, object_type, object_id, relation, subject_type, subject_id, subject_relation)
    where deleted_revision is null;
-- From a set to one subject, at any revision.
create index relationship_by_resource on relationship
    (tenant_id, object_type, object_id, relation, subject_type, subject_id, subject_relation, created_revision);
-- From a set to the sets in it, without reading past the single subjects.
create index relationship_to_sets on relationship (tenant_id, object_type, object_id, relation)
    where subject_relation <> '';

-- History is final: a row can only be marked as deleted, and only once.
create function relationship_is_final() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    if old.deleted_revision is not null then
        raise exception 'relationship % is already deleted', old.id using errcode = 'integrity_constraint_violation';
    end if;
    return new;
end
$$;
create trigger relationship_is_final before update on relationship
    for each row execute function relationship_is_final();

-- A revision never goes back and none is left out.
create function revision_goes_up_by_one() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    if new.revision <> old.revision + 1 then
        raise exception 'revision % cannot follow %', new.revision, old.revision
            using errcode = 'integrity_constraint_violation';
    end if;
    return new;
end
$$;
create trigger revision_goes_up_by_one before update on tenant
    for each row execute function revision_goes_up_by_one();

grant select, update (revision) on tenant to ${app_role};
grant select, insert, update (revoked_at) on api_key to ${app_role};
grant select, insert on schema_version to ${app_role};
grant select, insert, update (deleted_revision) on relationship to ${app_role};
