# Architecture

Wayleave answers one question for many applications: may this subject do this to this resource, and why? The answer comes from stored relationships and a schema, not from code in each application.

## Words

- **Object:** a type and an ID, `document:roadmap`.
- **Subject:** an object, `user:anna`, or everybody who has a relation to an object, `group:design#member`.
- **Relationship:** a stored fact, `document:roadmap#viewer@group:design#member`: members of the design group are viewers of the roadmap.
- **Schema:** the types, their relations with the subjects that each accepts, and permissions that are computed from relations.
- **Revision:** a number per tenant that every write increases. It names one state of the relationships.

## Modules

| Module | Contents | May depend on |
|---|---|---|
| `domain` | Schema language, relationships, evaluation with its limits | JDK only |
| `api` | The `.proto` file and the code generated from it | gRPC |
| `server` | HTTP and gRPC, SQL, tenants, caching | `domain`, `api` |
| `client` | Library for Java applications, with Spring Security | Jackson |
| `web` | The console, in the browser. It uses the public HTTP API with a key, see [ADR-0016](adr/0016-the-console-uses-a-key-like-any-client.md) | `docs/openapi.json` |

## Data model

```mermaid
erDiagram
    tenant ||--o{ api_key : has
    tenant ||--o{ schema_version : has
    tenant ||--o{ relationship : has
    tenant {
        bigint id
        bigint revision "last committed"
    }
    api_key {
        bytea hash "SHA-256 of a random key"
        text role "READER, WRITER or ADMIN"
    }
    schema_version {
        int version
        text source
    }
    tenant ||--o{ revision : has
    tenant ||--o| horizon : has
    tenant ||--o{ audit_log : has
    audit_log {
        text actor "the key"
        text action
        text resource
    }
    revision {
        timestamptz created_at
    }
    horizon {
        bigint oldest_revision "that can still be read"
    }
    relationship {
        text resource "type, ID and relation"
        text subject "type, ID and optional relation"
        bigint created_revision
        bigint deleted_revision "the highest number while it exists"
        timestamptz expires_at "infinity if it does not end"
    }
```

A relationship is never updated. Deleting it sets `deleted_revision`, so the state at revision R is every row with `created_revision <= R < deleted_revision`. The database accepts only the revision that the current transaction is taking, so what a past revision contains cannot change, whatever the service does. A check picks R once and reads only that state, however many queries it needs and whatever is written meanwhile.

## Writes and revisions

A write locks the row of its tenant, takes the next revision, stores its changes and commits. The lock is held until the commit, so within a tenant revisions become visible in their order and no later revision can appear before an earlier one. The price is that writes of one tenant wait for each other; tenants do not wait for each other. See [ADR-0002](adr/0002-one-revision-counter-per-tenant.md).

A write is a batch of changes that happens as a whole or not at all, with optional preconditions about relationships that must or must not exist.

## Evaluation

One recursive query reads every relationship that can matter for the question, and the service walks that graph in memory. If that is too much, more than 100 objects with the relations asked about them, the walk asks the database one level at a time instead: one query finds out whether the subject is named directly by any set of the current level, another reads the sets that the level refers to. Sets that were seen before are skipped, so cycles end. A set counts once, however many relationships lead to it. See [ADR-0001](adr/0001-evaluate-in-the-service.md) and [ADR-0015](adr/0015-one-query-reads-what-a-check-needs.md).

Permissions follow their rule: union, intersection, exclusion, and the same question about a related object. Circles in the relationships are fine, but no exclusion may depend on itself, see [ADR-0005](adr/0005-permissions-and-cycles.md).

Every answer explains itself. A "yes" shows the parts of the rule that were needed and the relationships that lead to the subject. A "no" shows what did not hold, or who excluded the subject. An explanation has at most 200 parts and says so if something was left out. `expand` turns the question around and shows everybody behind a permission as a tree.

Limits apply to the relationships that are followed in a row, to the sets and arrows that one check looks at, and to rules within rules. A set that is reached again through another relation is looked at again and counts again. What the check has already proven is used at any depth. A check that reaches a limit fails with an error. It is never answered with "allowed", and also not with "denied", because neither is known.

## Lists

`list-resources` finds what a subject may access and `list-subjects` who may access a resource. Both follow relationships from the known end and then check the candidates, unless the permission has neither an exclusion nor an intersection. All pages show the same state. See [ADR-0009](adr/0009-lists-find-candidates-and-check-them.md).

## Relationships that end

A relationship can have an end. A state is therefore a revision together with the last moment at which something expired, and the end takes effect without a write. A few seconds later an ordinary write deletes the row. See [ADR-0008](adr/0008-expiry-is-a-part-of-the-state.md).

## Changes as a stream

`GET /v1/watch` sends every write of the tenant as one event, in order and without gaps. A listener that was away goes on from the last token it has seen. The events are read from the relationship rows themselves, there is no second log. See [ADR-0010](adr/0010-changes-are-read-from-the-rows.md).

## HTTP and gRPC

Both lead to the same services, with the same keys, limits and error codes. gRPC on port 9090 has what applications call all the time: check, lists, write and watch. HTTP on port 8080 has everything. See [ADR-0012](adr/0012-grpc-next-to-http.md).

## Client library

The `client` module checks, writes, lists and watches, and answers `hasPermission(...)` in Spring Security. Without an answer from the service nobody gets in, also where a rule is turned around. See [ADR-0011](adr/0011-a-client-library-that-fails-closed.md).

## Changing the schema

`POST /v1/schema/preview` answers sample checks with the schema in force and with a new one and shows what differs. See [ADR-0013](adr/0013-a-schema-is-tried-before-it-is-used.md).

## Audit log

Every change of a relationship, a schema or a key is recorded with the key that made it. Triggers of the database write the log, and the service itself can only read it. See [ADR-0014](adr/0014-the-database-writes-the-audit-log.md).

## Consistency and memory

A check chooses which state may answer it, see [ADR-0006](adr/0006-consistency-is-chosen-per-question.md):

| Mode | State | For |
|---|---|---|
| `FULL`, the default | The latest one | Everything, unless there is a reason |
| `AT_LEAST` with a token | Not older than the write that returned the token | Content that was saved together with the token |
| `MINIMIZE_LATENCY` | At most five seconds old (`WAYLEAVE_MAX_STALENESS`), shared by all such checks | Lists and menus, where the action itself is checked again |

Answers are kept in memory by tenant, state, question and subject, also those that were found on the way. A state never changes, so they are never out of date. Identical checks at the same moment are worked out once.

Rows that only old states need are deleted after an hour. A check whose state was cleaned up while it was reading fails instead of answering, see [ADR-0007](adr/0007-old-states-are-forgotten.md).

## Tenants and keys

Every request carries an API key that belongs to exactly one tenant. The tenant comes from the key, never from the request, and every query names it. Keys are 256 random bits; only their SHA-256 hash is stored. See [ADR-0003](adr/0003-tenants-and-api-keys.md).

## Failure scenarios

| What happens | Result |
|---|---|
| The database is not reachable or too slow | Checks and writes fail with 503. Nothing is allowed from memory alone, because every request looks up its key |
| An instance has old answers in memory | They belong to old revisions, and a check for a newer one does not use them |
| A relationship ends while its "allowed" is in memory | The end makes a new state, and the old answer belongs to the old one |
| A state is cleaned up while a check reads it | The check fails with `state_expired` |
| A token of another tenant or of a lost write | Refused with `invalid_token` |
| A listener of the stream dies | It goes on from its last token. An event that it had not finished comes again |
| A listener is away for longer than old states are kept | 410 with `position_expired`, never a silent gap |
| An application does not reach the service | The library throws, and Spring Security denies |
| Two writers change the same relationship | One waits for the other, then sees its result |
| The process dies during a write | Nothing of the batch is visible, and its revision is given out again |
| A relationship refers to itself through others | The walk ends, access only if another path grants it |
| The graph is deeper or wider than the limits | The check fails with `limit_exceeded` |
| A relationship does not fit the schema, even one to delete | The whole batch is refused, with the reason |
| Two admins change the schema at the same time | The second one gets `schema_changed` if it said which version it expects |
| A write does not say who makes it | The database refuses it, because the audit log would have a gap |
| Two admins revoke each other's key | One of them succeeds. The last admin key stays |
| A request body is larger than 2 MB | It is refused before it is parsed |

## Phases

1. Relationship storage, schema model, direct and group checks.
2. Computed permissions, inheritance, exclusion, `expand` and explanations.
3. Consistency tokens, caching and garbage collection of old revisions.
4. Listing, watch stream, expiring relationships, client library.
5. Schema versioning with a preview of its effects, audit log, observability and load tests.
6. Web console.
