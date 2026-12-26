# ADR-0006: Every question chooses its consistency, and the default is full

Status: accepted

## Context

Answers are kept in memory, and there can be several instances. Two mistakes are possible, known together as the "new enemy" problem:

- Somebody loses access, and an instance still allows from memory.
- Somebody loses access and then a new version of a document is saved. A check for the new version uses the old state of the relationships.

Always asking for the latest state prevents both. But if relationships change all the time, every moment has a state of its own, and no answer is ever used twice.

## Decision

- **An answer is kept together with its revision.** A committed revision never changes, so a kept answer is never out of date. The only question is which revision a check uses.
- **Three modes.** `FULL` uses the latest state, `AT_LEAST` a state that is not older than a token, `MINIMIZE_LATENCY` a state that all such checks share for up to five seconds.
- **`FULL` is the default.** Who forgets the setting gets a slower answer and not a wrong one.
- **The latest revision costs no extra query.** Every request looks up its API key, and the same query reads the revision of the tenant. Whatever was written before the request was sent is in it. If the rest of the request takes more than a second to arrive, the revision is read again. A revoked key also stops at once, because keys are not kept in memory.
- **Every write returns a token.** It names the revision and carries a mark of the tenant, so a token of another tenant is an error. It is not a secret and grants nothing. Clients store it next to what they protect, for example with the version of a document.
- **A token that names a state after the latest one is refused.** It can only exist if the database lost writes.
- **The same question at the same moment is worked out once.** The others wait for that result, also if it is an error.

## Alternatives

- **Invalidating answers after writes** needs to know which answers a relationship took part in and messages between the instances. A message that is lost or late is a wrong "allowed".
- **Answers with a time to live** and no revision can mix two states in one check.
- **Reading from replicas** would need to know how far each one is. There is one database for now.

## Consequences

- With `FULL`, one write makes all kept answers of its tenant useless, because it makes a new state. `MINIMIZE_LATENCY` exists for tenants that write a lot.
- At least one query remains in every request. Nothing is allowed while the database is down.
- After the database is restored from a backup, the instances must be restarted, because revisions are given out again and memory would hold answers of the lost ones. A token of a lost write is refused only until the new revisions reach its number.
