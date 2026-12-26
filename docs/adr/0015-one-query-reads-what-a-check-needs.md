# ADR-0015: One query reads what a check needs

Status: accepted

## Context

[ADR-0001](0001-evaluate-in-the-service.md) lets the service walk the graph. Each step sent up to three queries, so a check through 20 folders took more than 60 round trips. The measurements showed that a recursive query finds the same rows in less than a millisecond. But such a query cannot subtract, so it cannot be the answer.

## Decision

A recursive query reads, and the service decides.

- The schema says which relations can matter for a question, whatever the relationships are. The query follows exactly these and returns every relationship on the way.
- The walk stays as it is and reads from memory instead of the database. Exclusions, limits and explanations do not change.
- **More than 100 places are too many.** A place is an object with the relation or permission that is asked about it. The same goes for more than 500 relationships, and for rules that are too large to look through on each check. Then the walk asks the database level by level as before. For wide graphs that is faster, because one query reads a whole level and the walk stops at the first answer.
- What is in memory knows for which sets it is complete. A question about any other set goes to the database. A mistake here costs time and never changes an answer.

## Consequences

- The number of queries no longer depends on the depth. [The benchmarks](../benchmarks.md) compare both ways.
- A check reads everything that could matter, even if the first relationship already grants access.
- For wide graphs the first query is wasted.
- A test asks random questions about random relationships in both ways and expects the same answers.
