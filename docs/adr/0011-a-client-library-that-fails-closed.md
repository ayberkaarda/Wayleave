# ADR-0011: The client library fails closed and depends on little

Status: accepted

## Context

Java applications should not write HTTP calls to ask for a permission, and those with Spring Security should be able to use its annotations. A mistake in this layer gives access without the service being wrong.

## Decision

- **The library is a module of its own that does not use the domain module.** It knows the HTTP API only, so an application gets Jackson and nothing of the service. It runs on Java 21.
- **No answer is an exception, never `false`.** A rule can be turned around: `!hasPermission(...)` would make "allowed" out of a failure. `WayleaveAuthorization` throws an `AuthorizationServiceException`, which Spring Security answers with "access denied" in both cases.
- **Spring Security is optional.** The classes for it are in a package of their own, and only applications that use them need it.
- **`Subjects` decides who somebody is for Wayleave.** The default uses the name of the authentication as the ID of a `user`. It refuses names with `#`, because `user:x#member` means everybody in a set. Somebody who has not signed in is nobody and gets no access, whatever the rule says, and an ID that is missing is an error.
- **Nothing is repeated on its own except the watch.** After a write without an answer only the application knows whether repeating is right.
- **The timeout is for the whole call**, up to the last byte of the answer. An answer that is not exactly as expected is no answer.
- **Checks use the latest state** unless the application chooses otherwise.

## Consequences

- An application cannot work without the service. That is the point of asking it, and a cache in the client would bring back access that was already taken away.
- `hasPermission` in an annotation is one HTTP call. For lists, `listResources` is one call for a whole page.
