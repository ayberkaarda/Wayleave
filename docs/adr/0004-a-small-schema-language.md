# ADR-0004: The schema is a small language of its own

Status: accepted

## Context

A schema is written and reviewed by people and must be impossible to abuse: it comes in through the API.

## Decision

A schema is text with types, relations and permissions:

```
type user {}

type group {
  relation member: user | group#member
}

type folder {
  relation viewer: user | group#member
  permission view = viewer
}

type document {
  relation parent: folder
  relation viewer: user | group#member
  relation banned: user
  permission view = (viewer + parent->view) - banned
}
```

A relation is stored and names the subjects that it accepts. A permission is computed: `+` is "in one of them", `&` is "in all of them", `-` is "but not in", and `parent->view` is "has `view` on the parent". See [ADR-0005](0005-permissions-and-cycles.md) for what the rules may not do. The parser and the validation are in `domain` and know nothing but this language: no expressions, no functions, no references to anything outside of the text. Every error names line and column, and the validation reports up to 100 errors at once. Of a name that is defined twice only the first definition is validated.

## Alternatives

- **JSON or YAML** needs no parser, but is hard to read once permissions are computed from other permissions.
- **A general policy language** can express more, and would need a sandbox and limits on what it may compute.

## Consequences

- The size of a schema, and the number of its types and relations, are limited.
- Relationships that do not fit the schema are refused when they are written, so a check never meets them.
