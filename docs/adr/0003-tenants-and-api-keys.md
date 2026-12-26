# ADR-0003: The API key decides the tenant

Status: accepted

## Context

Several applications or customers share one service. One must never see, change or influence the relationships of another. The callers are services, not people.

## Decision

- Each request carries an API key as a bearer token. The key belongs to one tenant and has one role: `READER` checks, `WRITER` also changes relationships, `ADMIN` also changes the schema.
- No request names a tenant. Repositories take the tenant as their first argument.
- The tenant is part of every primary key and index of tenant data, and tests check that nothing of one tenant shows up for another.
- A key is 256 bits from a secure random source. Only its SHA-256 hash is stored. A slow hash protects guessable passwords and would only add latency here.

## Consequences

- A leaked key must be replaced. Keys can be revoked one by one.
- The hash is looked up on each request; the lookup can be cached for a short time, which is then the longest time a revoked key keeps working.
