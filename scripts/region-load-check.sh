#!/usr/bin/env bash
# The request mix behind the memory figures in docs/reference/NYC_ROUTER_NOTES.md:
# 300 trip plans, half Melbourne and half New York, 8 in flight.
# Usage: scripts/region-load-check.sh <base-url> <vic-date YYYYMMDD> <nyc-date YYYYMMDD>
# Both dates must be inside the loaded snapshots. Exits non-zero unless all 300 are 200.
# The server's rate limits must be raised for this (BFF_PER_IP_RPS, BFF_PER_IP_BURST,
# BFF_RATE_LIMIT_RPS, BFF_RATE_LIMIT_BURST).
set -euo pipefail

base=${1:?base url}
vic="$base/api/v1/vic/trip/plan-proto?origin=VIC:vic:rail:FSS&destination=VIC:vic:rail:DNG&date=${2:?vic date}&time=0830"
nyc="$base/api/v1/nyc/trip/plan-proto?origin=NYC:subway:127&destination=NYC:subway:D43&date=${3:?nyc date}&time=0830"

codes=$(for _ in $(seq 1 150); do printf '%s\n%s\n' "$vic" "$nyc"; done |
  xargs -P 8 -I{} curl -s -o /dev/null -w '%{http_code}\n' '{}' | sort | uniq -c)
echo "$codes"
[ "$(echo "$codes" | awk '{print $1":"$2}')" = "300:200" ]
