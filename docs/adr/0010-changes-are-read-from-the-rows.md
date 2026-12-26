# ADR-0010: The watch stream is read from the rows that writes leave

Status: accepted

## Context

Applications keep copies of relationships, for example in a search index, or want to react to a change. They need every write, in order, also after they were away for a while.

## Decision

- **`GET /v1/watch` streams all writes of the tenant as server-sent events.** One event is one whole write, so whoever applies them always has a state that existed. Expired relationships arrive as deletions, and a new schema version is an event too.
- **There is no separate log.** A relationship row knows the revision that created it and the one that deleted it, so the changes of a write are a query. The log cannot disagree with the data, because it is the data.
- **There are no gaps.** Revisions of a tenant become visible in their order ([ADR-0002](0002-one-revision-counter-per-tenant.md)), so after revision 7 a reader can never find 6.
- **The ID of every event is a consistency token**, and `after` or `Last-Event-ID` goes on behind it. The service remembers nothing about its listeners.
- **A position that was cleaned up is an error**, 410 with `position_expired`. The horizon is asked after reading, as for checks ([ADR-0007](0007-old-states-are-forgotten.md)), so a slow listener does not miss anything without noticing.
- **Streams ask four times a second**, one small query each that also finds out whether the key still exists. A revoked key ends its streams, also those that are behind.

## Alternatives

- **`LISTEN`/`NOTIFY`** would save the queries. It needs a connection of its own on every instance and does not deliver what was sent while that was away, so the query would still be needed. It can be added as a wake-up call.
- **An outbox table** stores everything twice and helps only if other systems should read the database directly.

## Consequences

- Delivery is at least once: a listener that dies between its work and remembering the token sees the event again. It is exactly once if it stores both together.
- A listener may be away for as long as old states are kept, an hour by default.
- One write is sent as one event, so an event can have as many changes as a write.
- A tenant has at most 20 streams on one instance.
