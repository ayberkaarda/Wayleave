<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
    <img src="docs/images/logo.svg" alt="Wayleave" width="320">
  </picture>
</p>

<p align="center"><strong>An authorization service that answers "may this user do this to this resource, and why?" from stored relationships.</strong></p>

<p align="center">English | <a href="README.tr.md">Türkçe</a></p>

> **Work in progress.** Phase 1 of 6 is done: relationships, a schema language, and checks through groups. Consistency tokens, computed permissions and the console follow. See the [plan](docs/architecture.md#phases).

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

curl -X PUT localhost:8080/v1/schema -H "$KEY" -H "$JSON" -d '{"source":
  "type user {} type group { relation member: user | group#member } type document { relation viewer: user | group#member }"}'

curl localhost:8080/v1/relationships/write -H "$KEY" -H "$JSON" -d '{"changes": [
  {"operation": "TOUCH", "relationship": "document:roadmap#viewer@group:design#member"},
  {"operation": "TOUCH", "relationship": "group:design#member@user:anna"}]}'

curl localhost:8080/v1/check -H "$KEY" -H "$JSON" \
  -d '{"resource": "document:roadmap", "relation": "viewer", "subject": "user:anna"}'
```

The answer names the relationships that grant access:

```json
{"allowed": true, "revision": 2,
 "path": ["document:roadmap#viewer@group:design#member", "group:design#member@user:anna"]}
```

## Documentation

[Architecture](docs/architecture.md) and [decision records](docs/adr).

## License

Released under the [MIT License](LICENSE).
