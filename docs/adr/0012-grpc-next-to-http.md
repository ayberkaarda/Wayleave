# ADR-0012: gRPC for the calls that applications make all the time

Status: accepted

## Context

Checks are made on every request of an application, in any language. A generated client with one kept connection suits that. People, scripts and the console need plain HTTP.

## Decision

- **gRPC offers what applications do all the time:** check, both lists, write and watch. The schema, keys, `expand` and reading relationships are for people and stay with HTTP.
- **Both APIs call the same services.** The gRPC side only translates messages, so rules, limits, validation and answers cannot differ. A failure has the same code over both, as the reason of a `google.rpc.ErrorInfo`.
- **The `.proto` file is a module of its own** (`api`) with the code generated for Java. Relationships are written as text, as everywhere else.
- **What is missing is refused.** In a message, a missing field is empty, 0 or false. An operation, a precondition or a token that is not set is an error, not the first one of a list, "must not exist" or "from now on". Only two may be left out, as usual in lists: the cursor of the first page and the limit.
- **What is unknown is refused, too.** Protobuf keeps fields that it does not know and says nothing. An end of an access that arrives in a wrong type would be lost, and the access would stay. So a client must not be newer than the service.
- **The same API keys and roles.** A method that the list of roles does not know is refused, so a library cannot open something by accident. Health is on the management port.
- **An explanation is a list of steps with their depth,** and only sent if asked for. As a tree it could be nested deeper than the 100 levels that parsers accept.
- **A stream waits for its listener.** The next event is sent when the last ones were taken. A stream that nobody reads counts until its call is closed. If it cannot go on, it ends with the reason and not as if all were well.
- **A connection has at most 100 calls at a time** and ends after about an hour (gRPC varies the time by a tenth). Clients connect again by themselves.

## Alternatives

- **gRPC over the HTTP port through the servlet container** saves a port and needs HTTP/2 there, with its own surprises for streams. A port of its own is what the common tools expect.
- **Generating the HTTP API from the `.proto` file** gives one source, but worse errors and documentation for people.

## Consequences

- Two ports: 8080 and 9090. Neither speaks TLS, that is the job of what stands in front of them.
- The Java client library stays with HTTP, so applications do not get the gRPC libraries.
