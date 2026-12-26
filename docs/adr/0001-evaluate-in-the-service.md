# ADR-0001: Evaluate the graph in the service, not in recursive SQL

Status: accepted

## Context

A check follows relationships through groups, parents and computed permissions. PostgreSQL can do that with a recursive query, or the service can walk the graph and ask for one level after the other.

## Decision

The service walks the graph, breadth first, with one or two indexed queries per level.

- Exclusion and intersection do not fit into a recursive query, which can only add rows.
- The service can stop at the first path that grants access, count what it reads, and fail exactly at a limit.
- Parts of a walk can be cached and shared between checks. The result of one big query cannot.
- The walk can record the path for the explanation.

## Consequences

- A deep graph costs one round trip per level. Caching has to make up for it.
- The queries of one check are separate statements, so they must read one fixed revision instead of relying on a database snapshot.
- Both ways are to be measured on the same data in phase 5, and this record is to be updated with the numbers.
