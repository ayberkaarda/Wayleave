<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Wayleave" width="340">
</picture>

**An authorization service that answers "may this user do this to this resource, and why?" from stored relationships, with an answer that is never older than you allow.**

English | [Türkçe](README.tr.md)

[![CI](https://github.com/ayberkaarda/Wayleave/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Wayleave/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/check.png" alt="A check in the Wayleave console: user mira can view the roadmap, drawn as a path from mira over the group eng and the folders company and launch to the document, with a list of everybody else who can view it" width="900">

</div>

> **Pre-release.** All six phases are done and covered by integration, load and browser tests. There is no tagged release yet. See [Project status](#project-status).

**The problem.** "Members of the group may see the folder, and so every document in it, but not Teo" is a question that every application answers in its own code, and nobody can say later why somebody had access. Wayleave stores the facts as relationships and the rules as a schema, and answers for all applications. The idea is that of Google Zanzibar, in a size that one team can run.

**Worth a look:**

- **Every answer has a reason.** A "yes" lists the relationships that lead to the user, a "no" says who was excluded and where. The console draws it as a path ([ADR-0005](docs/adr/0005-permissions-and-cycles.md)).
- **Revoked means revoked.** Every write returns a token. A check that carries it never uses an older state, on any instance and whatever is in memory. A test takes access away again and again and asks a second instance at once ([ADR-0006](docs/adr/0006-consistency-is-chosen-per-question.md)).
- **Try a schema before it is in force.** The preview answers sample checks with the old and the new schema on the real relationships and shows which results change. Putting it in force fails if somebody else has changed the schema since then ([ADR-0013](docs/adr/0013-a-schema-is-tried-before-it-is-used.md)).
- **"Don't know" is never "yes".** A limit, an outage or a state that was cleaned up during the check is an error of its own. The Java client denies access for each of them ([ADR-0011](docs/adr/0011-a-client-library-that-fails-closed.md)).
- **20 nested folders in 1.3 ms instead of 43 ms.** One recursive query reads what a check needs, and the rules stay in plain Java. Measured against recursive SQL alone, with the numbers where SQL is faster ([ADR-0015](docs/adr/0015-one-query-reads-what-a-check-needs.md)).
- **The database writes the audit log.** Triggers record every change with the key that made it. The role of the running service cannot write, change or delete entries ([ADR-0014](docs/adr/0014-the-database-writes-the-audit-log.md)).
- **Random schemas against a second opinion.** Property tests make up schemas and relationships, with circles, and compare the service with a simple evaluator that was written only for the test.

## Demo

<img src="docs/images/demo.webp" alt="Recording of the console: kit can view the roadmap, a new schema is previewed and changes 4 of 24 sample checks, it is activated after a confirm step, and the same check is denied" width="900">

The recording shows the real console against a running stack. Kit is blocked on a folder, but the schema in force does not look at that. The preview shows what a better schema would change, and after it is activated the same question gets another answer.

## Features

- **Relationships.** `document:roadmap#viewer@group:design#member`: users, groups in groups, folders in folders. Written in batches that happen as a whole, with preconditions.
- **Schema language.** Types, relations and permissions with union, intersection, exclusion and inheritance from a parent. Mistakes are reported with line and column.
- **Check, expand, list.** May this user? Who may, as a tree? Which resources may this user see, and which users may see this resource, page by page from one state?
- **Consistency per question.** The latest state, not older than a token, or a few seconds old for speed.
- **Relationships that end.** Access until Friday ends on Friday, also in answers that are kept in memory.
- **Watch.** Every write as a stream, in order, at least once. After a break it goes on from the last token.
- **Schema versions** with a preview and protection against overwriting the work of somebody else.
- **Audit log** with filters by resource, subject, key and kind of change.
- **HTTP and gRPC** with the same rules, and a **Java client** (Java 21) with `hasPermission` for Spring Security.
- **Tenants** with keys for reading, writing and administration. Only hashes of the keys are stored.
- **Web console** for all of it, on a desktop and on a phone. Whatever changes access asks first.

Non-goals: signing users in, rules about attributes such as the time of day or the network, and operation in several regions.

## Architecture

```mermaid
flowchart LR
  UI["Web console<br/>React + TypeScript"]
  APP["Your application<br/>Java client or any gRPC client"]
  subgraph Service["Wayleave (Spring Boot, any number of instances)"]
    API["HTTP and gRPC<br/>keys, roles, tenants"]
    SNAP["Snapshots<br/>which state may answer"]
    EVAL["Evaluation<br/>rules in plain Java, limits"]
    MEM["Answers in memory<br/>by tenant and state"]
    WATCH["Watch stream"]
  end
  PG[("PostgreSQL<br/>relationships by revision,<br/>schemas, audit log")]
  OBS["Prometheus / Tempo / Grafana"]

  UI -- HTTP --> API
  APP -- "check, list, write" --> API
  API --> SNAP --> EVAL
  EVAL <--> MEM
  EVAL -- "one recursive query" --> PG
  API -- "write: next revision" --> PG
  PG -- "changes in order" --> WATCH -- events --> APP
  Service -.-> OBS
```

**Critical path: access is taken away, and the next check must know**

```mermaid
sequenceDiagram
  participant A as Application
  participant S1 as Instance 1
  participant S2 as Instance 2
  participant DB as PostgreSQL
  A->>S1: delete folder:plans#viewer@user:kit
  S1->>DB: lock tenant, revision 42, audit entry, commit
  S1-->>A: token of revision 42
  Note over A: stores the token with the document
  A->>S2: may kit view document:roadmap? at least as fresh as the token
  Note over S2: has an answer of revision 41 in memory
  S2->>DB: read the relationships at revision 42
  S2-->>A: denied, and why
```

The data model, the evaluation and the failure cases are in [docs/architecture.md](docs/architecture.md), the reasons are in [docs/adr/](docs/adr/).

## Guarantees

| Promise | Holds because |
|---|---|
| A check with the token of a write sees that write, on every instance | Answers are kept by tenant and state, and a state never changes ([ADR-0002](docs/adr/0002-one-revision-counter-per-tenant.md), [ADR-0006](docs/adr/0006-consistency-is-chosen-per-question.md)) |
| One answer comes from one state, however long it takes | All queries read one revision. If it was cleaned up meanwhile, the check fails ([ADR-0007](docs/adr/0007-old-states-are-forgotten.md)) |
| A list contains exactly what single checks allow | It finds candidates and checks each one ([ADR-0009](docs/adr/0009-lists-find-candidates-and-check-them.md)) |
| Reaching a limit never grants or denies | It is an error with a code of its own |
| No change without an audit entry | A trigger writes it in the same transaction ([ADR-0014](docs/adr/0014-the-database-writes-the-audit-log.md)) |
| A stored relationship always fits the schema in force | A schema that would break one is refused, and names it |

## Screenshots

Taken from the running stack with its sample data in a headless browser.

### Denied, and where

Teo would reach the document through the group, but is blocked on it.

![Denied check: the path of teo stops at a block before the document roadmap](docs/images/denied.png)

After the new schema, a block on a folder counts too. The rest of the way is dashed.

![Denied check: kit is blocked on the folder launch, the parent of the document](docs/images/denied-by-folder.png)

### No relationship

![Denied check: nothing connects noor and the roadmap](docs/images/no-match.png)

### A long way

Fourteen relationships in a row. The middle is folded and opens on request.

![Allowed check over eleven nested folders that are folded into one step](docs/images/long-path.png)

### No answer

A check that reaches a limit is neither allowed nor denied, and does not look like it.

![Check without an answer because more than 25 relationships in a row are needed](docs/images/limit.png)

### Expand

Everybody behind a permission, and what they are in it through.

![Tree of everybody who can view the document roadmap, except the blocked user teo](docs/images/expand.png)

### Relationships

![List of stored relationships with filters and a delete action](docs/images/relationships.png)

Deleting says in words what it does. The focus starts on Cancel.

![Confirm dialog before a relationship is deleted](docs/images/delete-dialog.png)

### Schema

The version in force and all earlier ones, with the key that activated them.

![Schema version 3 with its types and the history of versions](docs/images/schema.png)

![Editor for a draft of version 4 with 24 sample checks](docs/images/draft.png)

### Preview

Which results change, why, and through which part of the schema.

![Preview of version 4: 4 of 24 sample checks change, with reasons and the added parts of the schema](docs/images/preview.png)

![Confirm dialog that lists the four results that change](docs/images/activate-dialog.png)

### Watch

![Live stream with three writes](docs/images/watch.png)

### Audit log

![Audit log with time, change, relationship, key and revision](docs/images/audit.png)

### Keys

![List of API keys with their roles](docs/images/keys.png)

### Read-only key

A key that may only read is offered nothing else.

![The relationships for a reader key, without any action](docs/images/reader.png)

### Sign in

![Sign-in page that asks for an API key and offers the sample tenant](docs/images/sign-in.png)

### Phone

<p>
  <img src="docs/images/check-phone.png" alt="A check on a phone with the path from top to bottom" width="300">
  <img src="docs/images/preview-phone.png" alt="The preview of a schema on a phone" width="300">
</p>

## Modules

| Module | Contents |
|---|---|
| `domain` | Schema language, relationships and evaluation with its limits. It depends on the JDK only |
| `api` | The `.proto` file and the code generated from it |
| `server` | HTTP and gRPC, SQL, tenants, consistency and memory. Architecture tests check who may call whom |
| `client` | Library for Java applications, with Spring Security if it is there |
| `web` | The console. Its API types are generated from [docs/openapi.json](docs/openapi.json), which a test keeps current |

## Tech stack

| Area | Choice |
|---|---|
| Language | Java 25 (client: Java 21), TypeScript |
| Service | Spring Boot 4.2, Spring Security, gRPC, explicit SQL with `JdbcClient` |
| Data | PostgreSQL 18, Flyway |
| Memory | Caffeine in each instance, no shared cache ([why](docs/adr/0006-consistency-is-chosen-per-question.md)) |
| Console | React 19, Vite, TanStack Query, plain CSS |
| Observability | Micrometer, OpenTelemetry, Grafana |
| Tests | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright, k6 |

## Quick start

**Requirements:** Docker with Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Wayleave.git
cd Wayleave
docker compose up --build --wait
```

Open http://localhost:8090 and choose "Open the sample tenant". The API is on http://localhost:8080, its documentation on http://localhost:8080/docs, and gRPC on port 9090.

A second tenant is empty. Give it a schema and ask:

```sh
KEY="Authorization: Bearer demo-admin-key-change-me-0123456789"
JSON="Content-Type: application/json"

SCHEMA='
  type user {}
  type group { relation member: user | group#member }
  type folder { relation viewer: user | group#member  permission view = viewer }
  type document {
    relation parent: folder
    relation banned: user
    permission view = parent->view - banned
  }'

curl -X PUT localhost:8080/v1/schema -H "$KEY" -H "$JSON" \
  -d "{\"source\": \"$(echo "$SCHEMA" | tr '\n' ' ')\"}"

curl localhost:8080/v1/relationships/write -H "$KEY" -H "$JSON" -d '{"changes": [
  {"operation": "TOUCH", "relationship": "document:roadmap#parent@folder:plans"},
  {"operation": "TOUCH", "relationship": "folder:plans#viewer@group:design#member"},
  {"operation": "TOUCH", "relationship": "group:design#member@user:anna"}]}'

curl localhost:8080/v1/check -H "$KEY" -H "$JSON" \
  -d '{"resource": "document:roadmap", "permission": "view", "subject": "user:anna"}'
```

The answer says why (empty fields left out here):

```json
{"allowed": true, "revision": 2, "token": "wt_...", "explanation": {
  "question": "document:roadmap#view", "rule": "parent->view - banned", "allowed": true, "because": [
    {"question": "document:roadmap#parent->view", "allowed": true, "path": ["document:roadmap#parent@folder:plans"], "because": [
      {"question": "folder:plans#view", "rule": "viewer", "allowed": true, "because": [
        {"question": "folder:plans#viewer", "allowed": true, "path": ["folder:plans#viewer@group:design#member", "group:design#member@user:anna"]}]}]},
    {"question": "document:roadmap#banned", "allowed": false}]}}
```

A check that must not be older than a write carries its token:

```json
{"resource": "document:roadmap", "permission": "view", "subject": "user:anna",
 "consistency": {"mode": "AT_LEAST", "token": "wt_..."}}
```

`docker compose down -v` stops everything and deletes the data.

## In a Java application

With Spring Security, a permission is an annotation:

```java
@Configuration
@EnableMethodSecurity // without it nobody looks at the annotations
class Security {

    @Bean
    WayleaveAuthorization wayleave() {
        return new WayleaveAuthorization(new WayleaveClient(URI.create("http://localhost:8080"), apiKey));
    }

    @Bean
    static MethodSecurityExpressionHandler expressions(WayleaveAuthorization wayleave) {
        var handler = new DefaultMethodSecurityExpressionHandler();
        handler.setPermissionEvaluator(wayleave);
        return handler;
    }
}

@GetMapping("/documents/{id}")
@PreAuthorize("hasPermission(#id, 'document', 'view')")
public Document document(@PathVariable String id) { ... }
```

If the service does not answer, access is denied. Every write also arrives on a stream, for example to keep a search index current:

```java
client.watch(lastToken, event -> index.apply(event.changes(), event.token()));
```

Clients for other languages can be generated from [authorization.proto](api/src/main/proto/wayleave/v1/authorization.proto):

```sh
grpcurl -plaintext -import-path api/src/main/proto -proto wayleave/v1/authorization.proto \
  -H "$KEY" -d '{"resource": "document:roadmap", "permission": "view", "subject": "user:anna"}' \
  localhost:9090 wayleave.v1.Authorization/Check
```

## Observability

```sh
WAYLEAVE_TELEMETRY=true docker compose --profile observability up --build --wait
```

Grafana on http://localhost:3000 has a dashboard named Wayleave: checks by the source of their answer, latency, refused and failed requests, changes.

<img src="docs/images/grafana.png" alt="Grafana dashboard under a light load: checks per second, share answered from memory, latency percentiles, failures by code and changes of relationships" width="900">

Settings, metrics and what to do when something is wrong: [docs/operations.md](docs/operations.md).

## Benchmarks

`load/run.sh` fills a stack with 219,610 relationships, drives the API with k6 and compares every check with the answer that it must have. No answer was wrong and no request failed. Median of three rounds on one desktop computer that also ran other work:

| Scenario | p50 with 1 client | Requests/s with 32 clients |
|---|---:|---:|
| 5 nested folders, not in memory | 1.6 ms | 4,334 |
| 20 nested folders, not in memory | 2.4 ms | 2,167 |
| 1,000 groups, not in memory | 4.9 ms | 1,168 |
| Repeated questions with writes in between, a few seconds old is fine | 0.6 ms | 11,355 |
| The same, but always the latest state | 1.7 ms | 2,437 |
| Write 1 relationship | 2.8 ms | 330 |

Method, ranges, percentiles, the comparison with recursive SQL and what limits the numbers: [docs/benchmarks.md](docs/benchmarks.md).

## Running tests

```sh
./gradlew build                        # service and client: formatting, static analysis, all tests; needs Docker
cd web && pnpm install
pnpm lint && pnpm test && pnpm build   # console
pnpm e2e                               # console against the running stack
```

`scripts/smoke.sh` checks a running stack from the outside.

## CI

Every pull request has to pass these jobs:

| Job | Checks |
|---|---|
| `build` | Error Prone with warnings as errors, formatting, unit, property and integration tests against real PostgreSQL |
| `web` | Types, lint, formatting, component tests, production build |
| `stack` | The Compose stack from the outside: smoke test, browser tests on desktop and phone with accessibility checks, a short load test that checks every answer |
| `dependencies` | Known vulnerabilities in the locked dependencies of both builds |

## Security notes

- The keys and passwords in `docker-compose.yml` are examples. Do not use them anywhere else.
- The console of the demo stack hands out the key of the sample tenant. Set `WAYLEAVE_SAMPLE_KEY` to an empty value to stop that. Outside of a demo, put the console behind your login ([ADR-0016](docs/adr/0016-the-console-uses-a-key-like-any-client.md)).
- The service runs with a database role that cannot change past states, the audit log or the tables. Migrations run in a process of their own with another role.
- Compose publishes the ports only on the loopback address. Health and metrics are on a separate port that is not published. Put TLS in front of the service, because keys travel in a header.

## Project status

| Phase | Scope | Status |
|---|---|---|
| 1 | Relationships, tenants, schema, direct and group checks | Done |
| 2 | Computed permissions, inheritance, exclusion, expand, explanations | Done |
| 3 | Consistency tokens, answers in memory, clean-up of old states | Done |
| 4 | Lists, watch, expiry, gRPC, Java client | Done |
| 5 | Schema preview, audit log, observability, load tests | Done |
| 6 | Web console | Done |

### Known limitations

- Writes of one tenant happen one after the other. Several tenants do not wait for each other.
- Answers in memory belong to one state, so frequent writes make them short-lived for checks that need the latest one.
- A check follows at most 25 relationships in a row. What needs more is an error.
- A preview compares the sample checks that you choose, at most 50. It says nothing about others.
- Past states can be read for an hour. The audit log keeps every change, and nothing deletes its old entries.
- The audit log names a key, not a person. Give each person a key of their own.

## Project structure

```
domain/       schema language, relationships, evaluation
api/          gRPC definition
server/       the service, its migrations and tests
client/       Java library with Spring Security
web/          the console
deploy/       Grafana dashboard
load/         k6 scenarios
scripts/      sample data and smoke test
docs/         architecture, operations, benchmarks, decisions
```

## Documentation

| Document | Contents |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Data model, revisions, evaluation, consistency, tenants, failure cases |
| [docs/operations.md](docs/operations.md) | Ports, settings, metrics and what to do when something is wrong |
| [docs/benchmarks.md](docs/benchmarks.md) | Load tests: method, numbers and what limits them |
| [docs/adr/](docs/adr/) | Decision records |

## Contributing

Issues and pull requests are welcome. Run the tests above first. A change of the API also needs a new `docs/openapi.json` and `pnpm api` in `web`; a test says when it is missing. Migrations that are on `main` are never edited.

## License

Released under the [MIT License](LICENSE).
