-- V2 began to record revisions. Earlier ones of tenants that existed then are unknown, so nobody may read from there:
-- a stream would skip the changes without a word.
insert into horizon (tenant_id, oldest_revision)
select tenant_id, min(revision) from revision group by tenant_id having min(revision) > 1
on conflict (tenant_id) do nothing;
