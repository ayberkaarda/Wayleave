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
create index api_key_tenant on api_key (tenant_id) where revoked_at is null;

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
    -- The write that created it, and the place in that write. Numbers of its own keep tenants from seeing each other's
    -- activity.
    created_revision bigint not null,
    position         int    not null check (position >= 0),
    object_type      text collate "C" not null,
    object_id        text collate "C" not null,
    relation         text collate "C" not null,
    subject_type     text collate "C" not null,
    subject_id       text collate "C" not null,
    -- Empty if the subject is one object and not a set.
    subject_relation text collate "C" not null,
    -- The state at revision R has the rows with created_revision <= R < deleted_revision. The highest number means that
    -- the relationship exists.
    deleted_revision bigint not null default 9223372036854775807 check (deleted_revision > created_revision),
    primary key (tenant_id, created_revision, position)
);

create unique index relationship_exists_once on relationship
    (tenant_id, object_type, object_id, relation, subject_type, subject_id, subject_relation)
    where deleted_revision = 9223372036854775807;
-- From a set to one subject, at any revision.
create index relationship_by_resource on relationship
    (tenant_id, object_type, object_id, relation, subject_type, subject_id, subject_relation, deleted_revision);
-- From a set to the sets in it, without reading single subjects or what was deleted long ago.
create index relationship_to_sets on relationship (tenant_id, object_type, object_id, relation, deleted_revision)
    where subject_relation <> '';
-- To find one example of each kind without reading them all.
create index relationship_kind on relationship (tenant_id, object_type, relation, subject_type, subject_relation)
    where deleted_revision = 9223372036854775807;

-- Only the write that is taking a revision may use it: the row of the tenant must have been changed by this transaction.
-- What an earlier revision contains can therefore never change.
create function belongs_to_this_write(tenant bigint, used bigint) returns void
    language plpgsql stable set search_path = pg_catalog, public as
$$
begin
    if not exists (select from public.tenant t
                    where t.id = tenant and t.revision = used and t.xmin = pg_current_xact_id()::xid) then
        raise exception 'revision % is not the one that this transaction writes', used
            using errcode = 'integrity_constraint_violation';
    end if;
end
$$;

create function relationship_history_is_final() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    if tg_op = 'INSERT' then
        perform public.belongs_to_this_write(new.tenant_id, new.created_revision);
    elsif old.deleted_revision <> 9223372036854775807 then
        raise exception 'the relationship is already deleted' using errcode = 'integrity_constraint_violation';
    else
        perform public.belongs_to_this_write(new.tenant_id, new.deleted_revision);
    end if;
    return new;
end
$$;
create trigger relationship_history_is_final before insert or update on relationship
    for each row execute function relationship_history_is_final();

create function schema_version_is_new() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    perform public.belongs_to_this_write(new.tenant_id, new.created_revision);
    return new;
end
$$;
create trigger schema_version_is_new before insert on schema_version
    for each row execute function schema_version_is_new();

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
