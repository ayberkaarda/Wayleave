# ADR-0014: The database writes the audit log

Status: accepted

## Context

After an incident the question is who gave this access and when. The answer must be complete, also years later, while old states are deleted after an hour ([ADR-0007](0007-old-states-are-forgotten.md)).

## Decision

- **Triggers write the log** when a relationship, a schema version or a key changes, in the same transaction. No code path can change something and forget the entry, and no entry exists for a write that failed.
- **A change without an actor is refused by the database.** Every write says which key it is for. The end of a relationship has the actor `expiry`, the first key of a tenant `operator`.
- **The role of the service can only read the log.** It cannot add, change or delete an entry, and a trigger refuses changes for the owner of the schema as well.
- **One row per change,** with indexes by resource, subject and actor, so "who touched this document" and "what did this key do" do not read the whole log.
- **A revoked key stays revoked.** The database refuses to change that, or the log would be wrong about who could do what.
- **Only admin keys read it.**

## Alternatives

- **Writing it in the service** is easier to read, and one forgotten line makes the log wrong without a sign.
- **Keeping all old rows instead** has everything but the actor, and makes every check read among dead rows.

## Consequences

- Each change writes a second row with its indexes. [The benchmarks](../benchmarks.md) show what that costs. Checks do not read the log.
- The log grows with every change and nothing deletes it. Whoever has to delete personal data has to do that as the superuser of the database.
- The service names the key. Whoever takes over the service can name another one, but cannot change what is already there.
- Changes from before this version are not in the log.
- Services from before this version do not say who writes, so the database refuses their writes. Only ends of relationships that have expired still pass, with the right entry. Stop them before the migration. Checks go on.
