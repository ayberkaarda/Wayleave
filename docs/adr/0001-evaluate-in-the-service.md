# ADR-0001: Evaluate the graph in the service, not in recursive SQL

Status: accepted

## Context

A check follows relationships through groups, parents and computed permissions. PostgreSQL can do that with a recursive query, or the service can walk the graph and ask for one level after the other.

## Decision

The service walks the graph, breadth first, with a few indexed queries per level.

- Exclusion and intersection do not fit into a recursive query, which can only add rows.
- The service can stop at the first path that grants access, count what it reads, and fail exactly at a limit.
- Parts of a walk can be cached and shared between checks. The result of one big query cannot.
- The walk can record the path for the explanation.

## Consequences

- Reading level by level costs round trips for each level.
- The queries of one check are separate statements, so they must read one fixed revision instead of relying on a database snapshot.
- Measured on the same rows, reading level by level took 41.82 ms for 20 nested folders and a recursive query 0.63 ms. So [ADR-0015](0015-one-query-reads-what-a-check-needs.md) lets one query read the rows, which takes 1.17 ms with the rules in the service. See [the benchmarks](../benchmarks.md).
