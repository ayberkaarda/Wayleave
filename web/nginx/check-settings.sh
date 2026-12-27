#!/bin/sh
# Runs before nginx starts. The key becomes a part of a JSON text in the configuration, so quotes would break it.
set -eu
case "${SAMPLE_KEY:-}" in
  *[!A-Za-z0-9._~+/=-]*)
    echo "SAMPLE_KEY may only contain letters, digits and . _ ~ + / = -" >&2
    exit 1
    ;;
esac
