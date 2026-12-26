<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
    <img src="docs/images/logo.svg" alt="Wayleave" width="320">
  </picture>
</p>

<p align="center"><strong>An authorization service that answers "may this user do this to this resource, and why?" from stored relationships.</strong></p>

<p align="center">English | <a href="README.tr.md">Türkçe</a></p>

> **Work in progress.** Phase 4 of 6 is done: relationships, a schema language with computed permissions, checks that explain their answer, consistency tokens, lists, relationships that expire, a stream of changes, gRPC and a Java client library. Of phase 5, the preview for schema changes and the audit log are there, and so are metrics, traces, a dashboard and [measured results](docs/benchmarks.md). The console follows. See the [plan](docs/architecture.md#phases).

## Quick start

Needs Docker with Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Wayleave.git
cd Wayleave
docker compose up --build --wait
```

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

Every write returns a token. A check that carries it never uses an older state, on any instance and whatever is in memory:

```json
{"resource": "document:roadmap", "permission": "view", "subject": "user:anna",
 "consistency": {"mode": "AT_LEAST", "token": "wt_..."}}
```

Without `consistency`, a check uses the latest state.

## In a Java application

The `client` module needs Java 21. With Spring Security, a permission is an annotation:

```java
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

@GetMapping("/documents/{id}")
@PreAuthorize("hasPermission(#id, 'document', 'view')")
public Document document(@PathVariable String id) { ... }
```

If the service does not answer, access is denied.

Every write also arrives on a stream, in order. After a break it goes on from the last token:

```java
client.watch(lastToken, event -> index.apply(event.changes(), event.token()));
```

## gRPC

Check, lists, write and watch are also on port 9090, with the same keys and rules. Clients for any language can be generated from [authorization.proto](api/src/main/proto/wayleave/v1/authorization.proto):

```sh
grpcurl -plaintext -import-path api/src/main/proto -proto wayleave/v1/authorization.proto \
  -H "$KEY" -d '{"resource": "document:roadmap", "permission": "view", "subject": "user:anna"}' \
  localhost:9090 wayleave.v1.Authorization/Check
```

## Documentation

[Architecture](docs/architecture.md), [operations](docs/operations.md), [benchmarks](docs/benchmarks.md) and [decision records](docs/adr).

## License

Released under the [MIT License](LICENSE).
