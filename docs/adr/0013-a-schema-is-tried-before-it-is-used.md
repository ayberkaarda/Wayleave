# ADR-0013: A new schema can be tried on real relationships first

Status: accepted

## Context

One line in a schema can open or close thousands of objects, and it takes effect at once. The author should see what it does before that.

## Decision

- **`POST /v1/schema/preview` takes the new schema and up to 50 sample checks** and answers each with the schema in force and with the new one, about the same state. Where the answers differ, both come with their reasons. An error counts as an answer: a permission that is gone breaks applications too.
- **It also names relationships that the new schema does not accept,** one example of each kind and at most 100. While there are any, the schema cannot be put in force, and the checks are not run, because their answers would be about data that can never exist with it.
- **All of it is about one moment.** Version, state and misfits are read in one snapshot of the database.
- **Nothing is stored.** A draft lives with its author, for example in a repository. Both answers are worked out without the cache. So those of the new schema can never reach a real check, and an answer that happens to be in memory does not look like a difference.
- **`expectedVersion` ties the two steps together.** Putting a schema in force can name the version that it was compared with, and fails with `schema_changed` if somebody else was faster. It does not check that the new text is the one that was previewed.
- **Every version stays readable** for admins, with the key that wrote it. Going back is writing an old text again, as a new version.

## Alternatives

- **Comparing all possible checks** is exact and has no bound. Samples are what the author cares about.
- **Drafts in the service** need states, owners and a clean-up for something that version control does better.

## Consequences

- The preview is as good as its samples. It proves nothing about what was not asked.
- What is written after the preview is not in it. Misfits are checked again when the schema is put in force.
