#!/usr/bin/env bash
# Fills a fresh Compose stack and runs the load scenarios against it. Prints one CSV line for each run.
#   load/run.sh [repetitions]      SECONDS_EACH=10 VUS="1 32" SCENARIOS="depth:5 same" load/run.sh
set -euo pipefail
cd "$(dirname "$0")/.."
export MSYS_NO_PATHCONV=1
project=$(docker compose config --format json | sed -n 's/^  "name": "\(.*\)",$/\1/p')
k6() { # scenario, clients
  docker run --rm -i --network "${project}_default" -v "$(pwd -W 2> /dev/null || pwd)/load:/load:ro" \
    -e API=http://server:8080 -e KEY="${WAYLEAVE_ADMIN_KEY:-demo-admin-key-change-me-0123456789}" \
    -e SCENARIO="$1" -e VUS="$2" -e SECONDS="${SECONDS_EACH:-10}" -e OTHERS="${OTHERS:-150000}" \
    grafana/k6:2.4.0 run --quiet /load/check.js
}

if [ "${SEED:-yes}" = yes ]; then
  k6 seed 1
  docker compose exec -T postgres psql -U postgres -d wayleave -qc "vacuum analyze"
fi
# Not in the results: the first seconds measure the Java compiler.
[ "${WARM_UP:-yes}" = yes ] && for scenario in depth:20 groups:90 same; do SECONDS_EACH=15 k6 "$scenario" 32 > /dev/null; done

echo "scenario,clients,requests_per_second,p50_ms,p95_ms,p99_ms,max_ms,wrong_or_failed"
for _ in $(seq "${1:-1}"); do
  for scenario in ${SCENARIOS:-same busy busy-latest depth:1 depth:5 depth:10 depth:20 depth-denied:20 \
    groups:1 groups:10 groups:90 groups:1000 groups-denied:1000 list write:1 write:100}; do
    for clients in ${VUS:-1 32}; do k6 "$scenario" "$clients"; done
  done
done
