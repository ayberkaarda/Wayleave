<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
    <img src="docs/images/logo.svg" alt="Wayleave" width="320">
  </picture>
</p>

<p align="center"><strong>An authorization service that answers "may this user do this to this resource, and why?" from stored relationships.</strong></p>

<p align="center">English | <a href="README.tr.md">Türkçe</a></p>

> **Work in progress.** Phase 3 of 6 is done: relationships, a schema language with computed permissions, checks that explain their answer, consistency tokens, caching, lists and relationships that expire. A stream of changes, a client library and the console follow. See the [plan](docs/architecture.md#phases).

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

## Documentation

[Architecture](docs/architecture.md) and [decision records](docs/adr).

## License

Released under the [MIT License](LICENSE).
