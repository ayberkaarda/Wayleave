# ADR-0009: Lists find candidates first and check them if needed

Status: accepted

## Context

"Which documents may Anna view?" cannot be answered by checking every document: there may be millions, and Anna may view ten.

## Decision

- **Relationships are followed from the known end.** For resources from the subject towards the sets that contain it, for subjects from the resource inwards. This finds everything that might be in the list.
- **Exclusions and intersections are ignored on the way** and each candidate is checked afterwards. The schema shows which permissions have neither, directly or through others. For those the candidates are the answer.
- **A list that cannot be complete is an error**, like a check. More than 10,000 candidates, or ten times as many sets and relationships on the way, give `limit_exceeded`. Sets that name the same inner set count as one relationship to it.
- **All pages show the state of the first one.** The cursor names it and is signed together with the question. Used for another question it would leave out the beginning of the list, so it is refused. When that state has been cleaned up, after an hour, or was lost because the database was restored, the next page fails with `cursor_expired`, because a mix of two states could miss something.
- **A page may be shorter than asked for.** It checks at most 1,000 candidates and starts no further check two seconds after the candidates are known. Only a missing `nextCursor` marks the end.

## How this is tested

For random schemas and relationships, lists in both directions are compared with the simple evaluator of ADR-0005.

## Alternatives

- **A stored index of all answers** makes lists fast and every write slow, because one group can change millions of answers.

## Consequences

- Every page finds the candidates again. Going through a long list costs that much per page.
- A list is for showing. The action itself needs its own check, because a page can be older than the last write.
