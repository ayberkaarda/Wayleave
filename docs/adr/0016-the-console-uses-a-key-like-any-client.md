# ADR-0016: The console uses a key like any other client

Status: accepted

## Context

The console shows checks, relationships and schemas to people. The service knows no people, only keys ([ADR-0003](0003-tenants-and-api-keys.md)). A login for users is out of scope.

## Decision

- **Whoever opens the console enters an API key.** It stays in the `sessionStorage` of the tab. The console never writes it to an address or a log.
- **The console can do what the key can do.** `GET /v1/me` names the tenant and the role. What the role does not allow is not offered. The service checks every request all the same.
- **No privileged way in.** The console uses the public API on the same origin and nothing else. The types come from the committed OpenAPI document, and CI fails if they differ.
- The demo stack hands out the key of its sample tenant in `config.json`, so trying it needs no setup. If `WAYLEAVE_SAMPLE_KEY` is empty at the first start, nobody knows a key of that tenant and there is no sample data.

## Consequences

- The audit log names the key and not the person. A key for each person solves that.
- Signing out forgets the key in this tab only. A browser copies it into a duplicated tab, and can bring it back with a restored one. On a computer that others use, revoke the key.
- Outside of a demo the console belongs behind the login of the company.
