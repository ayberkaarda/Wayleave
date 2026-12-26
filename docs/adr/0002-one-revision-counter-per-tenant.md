# ADR-0002: One revision counter per tenant, locked until commit

Status: accepted

## Context

A revision must name one state for good. With a database sequence, transaction 7 can commit before transaction 6. Whoever reads "everything up to 7" in between misses 6 and finds it later, so the same revision would name two states.

## Decision

The last revision is a column on the row of the tenant. A write locks the row, adds one and keeps the lock until it commits.

## Alternatives

- **A sequence plus transaction snapshots** (`pg_current_xact_id`, `pg_snapshot`) allows writes in parallel. Tokens then carry a snapshot, comparing two of them is no longer comparing two numbers, and old transactions hold everything back. That is a lot to get right for write rates that authorization data rarely has.
- **A clock** needs a bound on clock differences and waits for it.

## Consequences

- Writes of one tenant are serial. One commit to disk limits their rate; batches raise it.
- A slow write holds up the other writes of its tenant, so batches have a size limit and lock waits have a timeout.
- Reads take no lock.
