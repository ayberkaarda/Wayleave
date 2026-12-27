-- A row that is born with its end would be gone at that revision without an entry in the audit log.
create or replace function relationship_history_is_final() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    if tg_op = 'INSERT' then
        if new.deleted_revision <> 9223372036854775807 then
            raise exception 'a new relationship cannot be deleted already' using errcode = 'integrity_constraint_violation';
        end if;
        perform public.belongs_to_this_write(new.tenant_id, new.created_revision);
    elsif old.deleted_revision <> 9223372036854775807 then
        raise exception 'the relationship is already deleted' using errcode = 'integrity_constraint_violation';
    else
        perform public.belongs_to_this_write(new.tenant_id, new.deleted_revision);
    end if;
    return new;
end
$$;

-- Of two versions from one write, the log would show one that was never in force.
create unique index schema_version_once_per_revision on schema_version (tenant_id, created_revision);

-- The list of versions and the log must name the same author.
create or replace function schema_version_is_new() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    perform public.belongs_to_this_write(new.tenant_id, new.created_revision);
    if new.created_by <> public.audit_actor() then
        raise exception 'the version names another key than the write' using errcode = 'integrity_constraint_violation';
    end if;
    return new;
end
$$;
