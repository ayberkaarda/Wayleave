# ADR-0008: Time is a part of the state

Status: accepted

## Context

A relationship can end by itself, for example access for a week. Answers are kept because a revision never changes (ADR-0006). But a relationship that ends at noon ends without a write: the answer "allowed" for the revision would be true before noon and false after.

## Decision

- **A state is a revision and a moment.** The moment is the last one at which something of the tenant expired. All times until the next end share it, so a tenant without ends still has one state per revision, and answers are kept as before.
- **A relationship ends exactly at its time** for every check that asks for the latest state, whether or not its row has been touched.
- **The clock of the database decides**, in the same query that looks up the API key. Instances with clocks that differ agree. That clock must not be set back: time servers slow it down instead, and a step back over an end brings the relationship back until the clock is there again.
- **An ended relationship is deleted a few seconds later by an ordinary write.** It gets a revision, at most 1,000 at a time, so whoever follows the changes sees the end. Until then it counts as deleted for checks, lists, preconditions and `CREATE`.

## Alternatives

- **Only deleting in the background** lets access live longer than promised, for as long as the background job is late or down.
- **An end for every kept answer** needs the earliest end of everything that the check looked at, also of what did not grant access. A mistake there is a wrong "allowed".

## Consequences

- The token of an answer names the moment too. A check with it never goes back to before an end that the answer already knew.
- `MINIMIZE_LATENCY` and `AT_LEAST` use a shared state that can be five seconds old. For them, an end that the token does not know can take effect that much later.
- A ban can expire too. Then access comes back at that time, as it was asked for.
