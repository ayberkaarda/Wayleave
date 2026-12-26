# Benchmarks

How long does a check take, what makes it slower, and what do the decisions in the [decision records](adr) cost? These numbers are not a capacity promise.

## Method

[`load/run.sh`](../load/run.sh) fills a fresh Compose stack with 219,610 relationships through the API and then runs k6 in a container. Each run takes 10 seconds, once with 1 and once with 32 clients that send the next request as soon as they have an answer. The script compares every check with the answer that it must have. **No answer was wrong and no request failed.**

The tables show the median of three rounds. The range is the lowest and the highest round. The raw numbers are in [`load.csv`](benchmarks/load.csv). They also count the requests, at most one per client, that were still running when the 10 seconds were over. So a rate with 32 clients is at most 3.2 requests/s too high, which matters only for writes of 100 relationships. The script does not count them any more.

Everything ran on one desktop computer on 26 December 2026: AMD Ryzen 5 7600 (6 cores, 12 threads), 32 GB of memory, Docker Desktop on Windows 11 with 12 processors and 15 GB. Clients, service and PostgreSQL shared it with other programs, so the ranges are wide. Telemetry was off.

## Checks that are not in memory

Every request asks about another user, so each answer must be worked out. "Folders" are nested: the user is in a group that may view the outermost one. "Groups" are next to each other, and only the last one has members.

| Scenario | p50, 1 client | p99, 1 client | Requests/s, 32 clients | Range | p50 | p99 |
|---|---:|---:|---:|---:|---:|---:|
| 1 folder | 1.5 ms | 2.3 ms | 4,600 | 4,438–4,768 | 6.2 ms | 16.9 ms |
| 5 folders | 1.6 ms | 4.9 ms | 4,334 | 4,267–4,405 | 6.6 ms | 18.1 ms |
| 10 folders | 1.7 ms | 9.6 ms | 1,948 | 1,293–4,098 | 13.4 ms | 61.9 ms |
| 20 folders | 2.4 ms | 12.7 ms | 2,167 | 1,665–2,666 | 12.1 ms | 53.6 ms |
| 20 folders, denied | 2.6 ms | 3.8 ms | 1,923 | 1,632–3,534 | 14.8 ms | 41.4 ms |
| 1 group | 1.6 ms | 2.6 ms | 4,298 | 3,898–4,822 | 6.5 ms | 18.8 ms |
| 10 groups | 1.5 ms | 2.1 ms | 4,313 | 3,255–4,563 | 6.5 ms | 18.9 ms |
| 90 groups | 2.1 ms | 3.6 ms | 2,623 | 2,065–2,695 | 10.6 ms | 39.4 ms |
| 1,000 groups | 4.9 ms | 7.7 ms | 1,168 | 1,034–1,220 | 26.1 ms | 52.4 ms |
| 1,000 groups, denied | 6.6 ms | 11.2 ms | 909 | 475–934 | 33.6 ms | 64.8 ms |

- **Depth costs little,** because one query reads the whole way ([ADR-0015](adr/0015-one-query-reads-what-a-check-needs.md)).
- **Width costs more.** Each group is something to look at. From 100 on, the walk reads level by level.

## Checks that can be in memory

500 questions through 10 folders, asked again and again. In the last two rows, 10 writes per second change the state at the same time.

| Scenario | p50, 1 client | p99, 1 client | Requests/s, 32 clients | Range | p50 | p99 |
|---|---:|---:|---:|---:|---:|---:|
| No writes | 0.6 ms | 3.1 ms | 5,986 | 4,082–7,497 | 4.1 ms | 21.2 ms |
| Writes, `MINIMIZE_LATENCY` | 0.6 ms | 2.0 ms | 11,355 | 5,620–11,489 | 2.3 ms | 8.5 ms |
| Writes, `FULL` | 1.7 ms | 4.2 ms | 2,437 | 1,486–3,696 | 11.1 ms | 42.2 ms |

An answer belongs to one state, and every write starts a new one. `FULL` always asks for the latest state, so little can be reused. `MINIMIZE_LATENCY` may use a state of the last five seconds and keeps its answers ([ADR-0006](adr/0006-consistency-is-chosen-per-question.md)). The first and the second row do the same work for most requests. That the second is faster shows how much the other programs disturb.

## Lists and writes

The list has 1,000 documents, asked for in pages of 100. The first page is measured.

| Scenario | p50, 1 client | p99, 1 client | Requests/s, 32 clients | Range | p50 | p99 |
|---|---:|---:|---:|---:|---:|---:|
| List | 5.0 ms | 7.8 ms | 1,170 | 1,091–1,258 | 26.0 ms | 53.4 ms |
| Write 1 relationship | 2.8 ms | 3.6 ms | 330 | 260–447 | 71.5 ms | 438.1 ms |
| Write 100 relationships | 40.8 ms | 105.1 ms | 27 | 20–28 | 1114.9 ms | 3855.2 ms |

Writes of one tenant happen one after the other, because each takes the next revision ([ADR-0002](adr/0002-one-revision-counter-per-tenant.md)). With 32 clients nearly all the time is waiting for a turn. Several tenants do not wait for each other.

### The audit log

The same writes with the trigger of the audit log switched off:

| Scenario | p50, 1 client | p99, 1 client | Requests/s, 32 clients | Range | p50 | p99 |
|---|---:|---:|---:|---:|---:|---:|
| Write 1 relationship | 2.8 ms | 3.5 ms | 410 | 381–434 | 66.7 ms | 218.1 ms |
| Write 100 relationships | 36.3 ms | 51.6 ms | 32 | 31–34 | 931.0 ms | 3041.2 ms |

For one client the log costs nothing that can be seen with 1 relationship, and about 13 % with 100. These runs came last, on a larger table, so take the difference as an estimate.

## The service or recursive SQL

Three ways to answer the same questions about the same rows, one after the other in one process, without HTTP and without memory. Median of 500 denied checks each, about users that are in another group:

| Question | Level by level | One query, rules in the service | Recursive SQL alone |
|---|---:|---:|---:|
| 1 folder | 5.41 ms | 0.94 ms | 0.68 ms |
| 5 folders | 12.95 ms | 0.97 ms | 0.67 ms |
| 10 folders | 22.75 ms | 1.06 ms | 0.89 ms |
| 20 folders | 43.00 ms | 1.27 ms | 0.72 ms |
| 10 groups | 3.37 ms | 0.95 ms | 0.66 ms |
| 90 groups | 3.85 ms | 1.49 ms | 0.79 ms |
| 1,000 groups, over the limit | 7.52 ms | 8.87 ms | 1.80 ms |

- Recursive SQL alone is the fastest. It only works for schemas in which nothing takes access away, and it cannot explain its answer.
- One query for the rows and the rules in the service comes close to that and keeps both.
- Reading level by level needs up to three round trips for each folder. That was the first version of the service.

All numbers, with allowed checks and the 95th percentile, are in [`recursive-sql.csv`](benchmarks/recursive-sql.csv).

## Run it yourself

```sh
docker compose up --build --wait
load/run.sh 3                                    # about 25 minutes
SEED=no SCENARIOS="depth:5 same" load/run.sh     # more of some, with the same data
./gradlew :server:benchmark                      # recursive SQL, needs Docker
```

Use a stack without data that you want to keep.
