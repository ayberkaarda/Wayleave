# ADR-0007: Old states are forgotten, and a check notices it

Status: accepted

## Context

Deleting a relationship only marks its row, so checks that already started can finish with their state. Without a clean-up these rows stay forever. With one, a row can disappear while a check still needs it. If the row was a ban, the check would allow.

## Decision

- **States stay readable for an hour after they were replaced** (`wayleave.history.retention`, at least one minute). The time counts from the turn of the writer that replaced the state, which is a little before its commit. Checks use states that are at most a few seconds old.
- **The horizon comes first.** The clean-up first stores the oldest revision that can still be read, and then deletes rows that only older states contain, in small batches.
- **Every evaluation asks for the horizon after its last query.** If its state is behind the horizon, the result is thrown away and the check fails with `state_expired`. If it is not, nothing can have been missing, because rows are deleted only after the horizon has moved.
- **The database refuses to delete anything that a readable state contains**, and the horizon cannot go back.
- **Tokens never get too old.** A token asks for a state at least as new as its own, and the latest one always is.

## Alternatives

- **Trusting the hour** would be right almost always, and wrong without a sign after a long pause of the process.
- **One long transaction per check** would give the same protection through the database, but holds a connection for the whole walk and keeps the database from cleaning up.

## Consequences

- One small query more for every check that is not answered from memory.
- States older than the retention cannot be examined. What happened is the subject of the audit log, which comes in a later phase.
