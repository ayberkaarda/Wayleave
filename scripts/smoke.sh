#!/bin/sh
# Checks a running stack from the outside.
set -eu
API=${API:-http://localhost:${WAYLEAVE_PORT:-8080}}
KEY=${WAYLEAVE_ADMIN_KEY:-demo-admin-key-change-me-0123456789}
call() { # method, path, body
  curl -sS -X "$1" "$API$2" -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' --data "$3"
}
expect() { # what, text, answer
  case "$3" in *"$2"*) echo "ok   $1" ;; *) echo "FAIL $1: $3" >&2; exit 1 ;; esac
}
id=smoke-$(date +%s)
expect "a request without a key is refused" 401 "$(curl -s -o /dev/null -w '%{http_code}' "$API/v1/schema")"
expect "a schema is accepted" '"version"' "$(call PUT /v1/schema \
  '{"source":"type user {} type group { relation member: user | group#member } type document { relation viewer: user | group#member relation banned: user permission view = viewer - banned }"}')"
expect "relationships are written" '"revision"' "$(call POST /v1/relationships/write \
  "{\"changes\":[{\"operation\":\"TOUCH\",\"relationship\":\"document:$id#viewer@group:$id#member\"},{\"operation\":\"TOUCH\",\"relationship\":\"group:$id#member@user:anna\"}]}")"
check="{\"resource\":\"document:$id\",\"permission\":\"view\",\"subject\":\"user:anna\"}"
expect "a member of the group may view" '"allowed":true' "$(call POST /v1/check "$check")"
expect "everybody behind the permission is listed" '"user:anna"' "$(call POST /v1/expand "{\"resource\":\"document:$id\",\"permission\":\"view\"}")"
expect "the document is in the list of the member" "document:$id" \
  "$(call POST /v1/list-resources '{"type":"document","permission":"view","subject":"user:anna","limit":200}')"
written=$(call POST /v1/relationships/write "{\"changes\":[{\"operation\":\"DELETE\",\"relationship\":\"group:$id#member@user:anna\"}]}")
token=$(printf '%s' "$written" | sed 's/.*"token":"\([^"]*\)".*/\1/')
expect "after leaving the group nothing is left" '"allowed":false' \
  "$(call POST /v1/check "${check%\}},\"consistency\":{\"mode\":\"AT_LEAST\",\"token\":\"$token\"}}")"
expect "the stream goes on after a token" "document:$id#viewer@user:ben" "$(
  call POST /v1/relationships/write "{\"changes\":[{\"operation\":\"TOUCH\",\"relationship\":\"document:$id#viewer@user:ben\"}]}" >/dev/null
  curl -sN --max-time 3 "$API/v1/watch?after=$token" -H "Authorization: Bearer $KEY" || true)"
# An empty message without a key. The status comes from the interceptor, so the port, HTTP/2 and the keys work.
if curl -V | grep -q HTTP2; then
  expect "the gRPC API refuses a call without a key" "grpc-status: 16" "$(
    curl -s -D - -o /dev/null --http2-prior-knowledge -X POST -H 'Content-Type: application/grpc' -H 'TE: trailers' \
      --data-binary '' "http://localhost:${WAYLEAVE_GRPC_PORT:-9090}/wayleave.v1.Authorization/Check")"
else
  echo "skip the gRPC API: this curl cannot speak HTTP/2"
fi
