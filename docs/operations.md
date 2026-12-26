# Operations

## Processes and ports

| Port | Purpose | Published by Compose |
|---|---|---|
| 8080 | HTTP API and its documentation | Yes, on the loopback address |
| 9090 | gRPC API | Yes, on the loopback address |
| 8081 | `/actuator/health`, `/actuator/prometheus` | No |
| 8090 | Web console, which passes `/v1` on to the service | Yes, on the loopback address |
| 3000 | Grafana, only with the `observability` profile | Yes, on the loopback address |

A separate run changes the database schema, with the credentials of the owner role. The service itself cannot do that. Stop services from before the audit log before its migration, see [ADR-0014](adr/0014-the-database-writes-the-audit-log.md).

## Settings

| Variable | Default | Meaning |
|---|---|---|
| `WAYLEAVE_DB_POOL_SIZE` | 20 | Database connections |
| `WAYLEAVE_DB_SOCKET_TIMEOUT` | 30 | Seconds without a word from the database after which a connection counts as broken. Must be longer than the statement timeout |
| `WAYLEAVE_CACHE_SIZE` | 64MB | Roughly the memory for answers, shared by all tenants |
| `WAYLEAVE_MAX_STALENESS` | 5s | How old an answer may be for checks that accept an older one |
| `WAYLEAVE_HISTORY_RETENTION` | 1h | How long past states can be read, by checks and by the watch stream |
| `WAYLEAVE_TELEMETRY` | `false` | Sends metrics and traces with OTLP |
| `WAYLEAVE_OTLP` | `http://localhost:4318` | The collector |
| `WAYLEAVE_TRACE_SAMPLING` | 1.0 | Share of requests that are traced. Lower it under load |

## Seeing what happens

```sh
WAYLEAVE_TELEMETRY=true docker compose --profile observability up --build --wait
```

Grafana is on http://localhost:3000 with a dashboard named Wayleave. Traces of checks show the evaluation as a step of its own, if there was one. Containers log JSON in the Elastic Common Schema.

| Metric | Meaning | Look into it when |
|---|---|---|
| `wayleave.checks` | Checks by the source of the answer: `memory`, `shared` with the same question at the same time, or `evaluated` | The share from memory falls. Every write starts a new state, and answers belong to a state |
| `wayleave.evaluation` | Time to work out an answer from the database | It rises: deeper nesting, larger groups or a slow database |
| `wayleave.failures` | Refused and failed requests by the code that the client got | `unavailable`, `busy`, `state_expired` or `internal_error` appear. Applications must deny access for these |
| `wayleave.changes`, `wayleave.expired` | Changes of relationships that clients asked for, and relationships that the regular run deleted at their end. A few are missing there, because a write or a new schema was faster | |
| `wayleave.watch.streams`, `wayleave.watch.events` | Open streams of this instance, and writes sent to them | Streams disappear: listeners do not come back |
| `wayleave.history.deleted` | Relationships that no readable state contained any more | It stays at zero although relationships are deleted: the table only grows |
| `hikaricp.connections.pending` | Requests waiting for a connection | It stays above zero |
