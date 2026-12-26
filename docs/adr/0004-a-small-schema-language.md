# ADR-0004: The schema is a small language of its own

Status: accepted

## Context

A schema is written and reviewed by people and must be impossible to abuse: it comes in through the API.

## Decision

A schema is text with types and relations:

```
type user {}

type group {
  relation member: user | group#member
}

type document {
  relation viewer: user | group#member
}
```

A relation names the subjects that it accepts. The parser and the validation are in `domain` and know nothing but this language: no expressions, no functions, no references to anything outside of the text. Every error names line and column, and all errors of the validation are reported at once.

## Alternatives

- **JSON or YAML** needs no parser, but is hard to read once permissions are computed from other permissions.
- **A general policy language** can express more, and would need a sandbox and limits on what it may compute.

## Consequences

- The size of a schema, and the number of its types and relations, are limited.
- Relationships that do not fit the schema are refused when they are written, so a check never meets them.
