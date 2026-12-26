-- Who changed what. Written by the triggers below and by nothing else, so no way of changing something can forget it
-- (docs/adr/0014). It has no revision numbers of old states to keep and is never cleaned up.
create table audit_log (
    tenant_id  bigint      not null references tenant,
    -- In the order of time, and without telling a tenant how much others do.
    id         uuid        not null default uuidv7(),
    -- Not the start of the transaction, which may have waited for others before its turn.
    at         timestamptz not null default clock_timestamp(),
    -- The key, or what the service does by itself.
    actor      text        not null check (actor ~ '^key_[0-9a-f]{16}$' or actor in ('expiry', 'operator')),
    action     text        not null check (action in ('RELATIONSHIP_CREATED', 'RELATIONSHIP_DELETED',
                                                      'RELATIONSHIP_EXPIRED', 'SCHEMA_ACTIVATED',
                                                      'KEY_CREATED', 'KEY_REVOKED')),
    revision   bigint,
    -- document:roadmap, viewer and group:design#member. Only for relationships.
    resource   text collate "C",
    relation   text collate "C",
    subject    text collate "C",
    expires_at timestamptz,
    -- The version of a schema, or the ID and the role of a key.
    detail     text,
    primary key (tenant_id, id)
);
create index audit_log_resource on audit_log (tenant_id, resource, id) where resource is not null;
create index audit_log_subject on audit_log (tenant_id, subject, id) where subject is not null;
create index audit_log_actor on audit_log (tenant_id, actor, id);
-- Everything that was deleted was created before, so among all entries creations are never hard to find.
create index audit_log_action on audit_log (tenant_id, action, id) where action <> 'RELATIONSHIP_CREATED';

create function audit_actor() returns text
    language plpgsql stable set search_path = pg_catalog, public as
$$
declare
    actor text := current_setting('wayleave.actor', true);
begin
    if coalesce(actor, '') = '' then
        raise exception 'nobody said who makes this change' using errcode = 'integrity_constraint_violation';
    end if;
    return actor;
end
$$;

-- These run with the rights of the owner. The service itself can only read the log.
create function audit_relationship() returns trigger
    language plpgsql security definer set search_path = pg_catalog, public as
$$
declare
    ended boolean := tg_op = 'UPDATE' and new.expires_at <= statement_timestamp();
begin
    insert into public.audit_log (tenant_id, actor, action, revision, resource, relation, subject, expires_at)
    values (new.tenant_id,
            case when ended then 'expiry' else public.audit_actor() end,
            case when ended then 'RELATIONSHIP_EXPIRED'
                 when tg_op = 'UPDATE' then 'RELATIONSHIP_DELETED'
                 else 'RELATIONSHIP_CREATED' end,
            case when tg_op = 'UPDATE' then new.deleted_revision else new.created_revision end,
            new.object_type || ':' || new.object_id,
            new.relation,
            new.subject_type || ':' || new.subject_id
                || case when new.subject_relation = '' then '' else '#' || new.subject_relation end,
            nullif(new.expires_at, 'infinity'));
    return null;
end
$$;
create trigger audit_relationship after insert or update on relationship
    for each row execute function audit_relationship();

create function audit_schema() returns trigger
    language plpgsql security definer set search_path = pg_catalog, public as
$$
begin
    insert into public.audit_log (tenant_id, actor, action, revision, detail)
    values (new.tenant_id, public.audit_actor(), 'SCHEMA_ACTIVATED', new.created_revision, 'version ' || new.version);
    return null;
end
$$;
create trigger audit_schema after insert on schema_version
    for each row execute function audit_schema();

-- Otherwise a key could come back to life, and the log would call that a revocation.
create function revoked_is_final() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    if old.revoked_at is not null or new.revoked_at is null then
        raise exception 'a key can only be revoked, and only once' using errcode = 'integrity_constraint_violation';
    end if;
    return new;
end
$$;
create trigger revoked_is_final before update on api_key
    for each row execute function revoked_is_final();

create function audit_key() returns trigger
    language plpgsql security definer set search_path = pg_catalog, public as
$$
begin
    insert into public.audit_log (tenant_id, actor, action, detail)
    values (new.tenant_id, public.audit_actor(),
            case when tg_op = 'UPDATE' then 'KEY_REVOKED' else 'KEY_CREATED' end,
            new.id || ' ' || new.role);
    return null;
end
$$;
create trigger audit_key after insert or update on api_key
    for each row execute function audit_key();

create function audit_is_final() returns trigger
    language plpgsql set search_path = pg_catalog, public as
$$
begin
    raise exception 'the audit log is append-only' using errcode = 'integrity_constraint_violation';
end
$$;
create trigger audit_is_final before update or delete or truncate on audit_log
    for each statement execute function audit_is_final();

revoke execute on function audit_relationship(), audit_schema(), audit_key() from public;
grant select on audit_log to ${app_role};
