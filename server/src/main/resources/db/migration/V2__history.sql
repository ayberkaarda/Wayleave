-- When each revision was taken. Tells which states are old enough to be forgotten (docs/adr/0007).
create table revision (
    tenant_id  bigint      not null references tenant,
    revision   bigint      not null check (revision > 0),
    -- The time at which the writer had its turn, not the start of its transaction, so times follow the revisions.
    created_at timestamptz not null default clock_timestamp(),
    primary key (tenant_id, revision)
);
insert into revision (tenant_id, revision) select id, revision from tenant where revision > 0;

-- States before this revision can no longer be read. A tenant without a row still has all of them.
create table horizon (
    tenant_id       bigint primary key references tenant,
    oldest_revision bigint not null check (oldest_revision > 0)
);

create index relationship_gone on relationship (tenant_id, deleted_revision)
    where deleted_revision <> 9223372036854775807;

create function revision_is_new() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    perform public.belongs_to_this_write(new.tenant_id, new.revision);
    return new;
end
$$;
create trigger revision_is_new before insert on revision
    for each row execute function revision_is_new();

create function horizon_moves_forward() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    if tg_op = 'UPDATE' and (new.tenant_id <> old.tenant_id or new.oldest_revision < old.oldest_revision) then
        raise exception 'the horizon cannot go back' using errcode = 'integrity_constraint_violation';
    end if;
    if new.oldest_revision > (select t.revision from public.tenant t where t.id = new.tenant_id) then
        raise exception 'the horizon cannot pass the current revision' using errcode = 'integrity_constraint_violation';
    end if;
    return new;
end
$$;
create trigger horizon_moves_forward before insert or update on horizon
    for each row execute function horizon_moves_forward();

-- Only what no readable state contains may be deleted.
create function only_the_unreadable_is_deleted() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
declare
    oldest bigint := (select h.oldest_revision from public.horizon h where h.tenant_id = old.tenant_id);
    needed boolean;
begin
    if tg_table_name = 'revision' then
        needed := old.revision >= oldest;
    else
        needed := old.deleted_revision > oldest;
    end if;
    if coalesce(needed, true) then
        raise exception 'a state that can still be read contains this row'
            using errcode = 'integrity_constraint_violation';
    end if;
    return old;
end
$$;
create trigger only_the_unreadable_is_deleted before delete on revision
    for each row execute function only_the_unreadable_is_deleted();
create trigger only_the_unreadable_is_deleted before delete on relationship
    for each row execute function only_the_unreadable_is_deleted();

grant select, insert, delete on revision to ${app_role};
grant select, insert, update (oldest_revision) on horizon to ${app_role};
grant delete on relationship to ${app_role};
