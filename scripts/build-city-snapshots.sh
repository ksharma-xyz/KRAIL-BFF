#!/usr/bin/env bash
# Downloads the Melbourne and New York timetables and builds their router snapshots.
# Usage: scripts/build-city-snapshots.sh <work-dir> [window-start YYYY-MM-DD] [window-days]
# Snapshots land in <work-dir>/router-snapshot-{vic,nyc}.bin. Nothing is published.
# Gradle needs GITHUB_TOKEN (or gpr.token in local.properties), see settings.gradle.kts.
set -euo pipefail

work=$(mkdir -p "$1" && cd "$1" && pwd)
start=${2:-$(date +%Y-%m-%d)}
days=${3:-30}
agent="krail-bff/1.0 (https://github.com/ksharma-xyz/KRAIL-BFF)"
# The resource id in this URL has changed before; take it from the dataset page:
# https://opendata.transport.vic.gov.au/dataset/gtfs-schedule
vic_url=${VIC_GTFS_URL:-https://opendata.transport.vic.gov.au/dataset/3f4e292e-7f8a-4ffe-831f-1953be0fe448/resource/8af7737c-5c9e-4022-aa98-911aa04370a7/download/gtfs.zip}
nyc_base=https://rrgtfsfeeds.s3.amazonaws.com

fetch() { # url file max-bytes
  curl -fsS --retry 3 --max-time 900 --max-filesize "$3" -A "$agent" -o "$2" "$1"
}

mkdir -p "$work/vic" "$work/nyc"
fetch "$vic_url" "$work/vic/gtfs.zip" 600000000
for folder in 2 3 4 11; do
  mkdir -p "$work/vic/$folder"
  unzip -o -q -p "$work/vic/gtfs.zip" "$folder/google_transit.zip" > "$work/vic/$folder/google_transit.zip"
done
for name in gtfs_supplemented gtfs_bx gtfs_b gtfs_m gtfs_q gtfs_si gtfs_busco gtfslirr gtfsmnr; do
  fetch "$nyc_base/$name.zip" "$work/nyc/$name.zip" 100000000
done

cd "$(dirname "$0")/.."
for region in vic nyc; do
  ./gradlew :server:routerBench -q -PgtfsDir="$work/$region" -Pregion="$region" \
    -PsnapshotOut="$work/router-snapshot-$region.bin" -PwindowStart="$start" -PwindowDays="$days"
done
