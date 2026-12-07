#!/usr/bin/env bash
# Usage: loadtest/run.sh <scenario> [vus] [duration]   scenario: me|status|history|deduct|checkin|mixed
# NETWORK / BASE_URL: run k6 inside the app's Docker network instead of going through the host NAT.
set -euo pipefail
cd "$(dirname "$0")"
NET_ARGS=()
if [[ -n "${NETWORK:-}" ]]; then NET_ARGS=(--network "$NETWORK"); fi
docker run --rm -i "${NET_ARGS[@]}" -v "$PWD":/scripts -w /scripts \
  -e BASE_URL="${BASE_URL:-http://host.docker.internal:8080}" \
  -e SCENARIO="$1" -e VUS="${2:-64}" -e DURATION="${3:-30s}" -e USERS="${USERS:-2000}" \
  grafana/k6:latest run --quiet script.js
