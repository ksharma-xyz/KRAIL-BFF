# New York (MTA) and router date windows

Sibling to [`VIC_ROUTER_DESIGN.md`](VIC_ROUTER_DESIGN.md) (core design) and
[`WORLD_REGIONS_NOTES.md`](WORLD_REGIONS_NOTES.md) (single-feed regions).

## Region

`nyc` in `RegionRegistry`, nine zips from `https://rrgtfsfeeds.s3.amazonaws.com/`
(listed on mta.info/developers):

| Zip | Stop id namespace | Note |
|---|---|---|
| `gtfs_supplemented.zip` | `subway` | Subway and SIR with the coming week's service changes |
| `gtfs_bx`, `_b`, `_m`, `_q`, `_si`, `_busco` `.zip` | `bus` | One stop numbering; quarterly |
| `gtfslirr.zip` | `lirr` | `calendar_dates` only |
| `gtfsmnr.zip` | `mnr` | `calendar_dates` only |

Public ids look like `NYC:subway:127`. A missing zip fails the build.

Not in these feeds: Staten Island Ferry, AirTrain JFK, PATH, NJ Transit
(including the Port Jervis and Pascack Valley lines). LIRR and Metro-North
transfers are trip-to-trip rows, so their interchanges are generated walks.
41 bus stop ids differ by up to 150 m between the borough and company zips;
both positions answer to the id.

MTA data terms: serve from our own server, do not alter the data, do not state
or imply it is accurate or timely. Logos and line symbols need a licence.

## Date window and coverage

`routerBench -PwindowStart=YYYY-MM-DD -PwindowDays=30` keeps only trips that run
in the window (plus a day either side). The model covers the dates **every**
feed has, narrowed to the window; a query outside them gets
`422 date_not_covered`. New York's bus zips end months before its subway, so an
expired bus feed closes the whole region rather than answering without buses.

Prefer 30 days: with a weekly rebuild it survives two or three failed runs.

## Measured (29 Dec 2026, Apple Silicon, JDK 17)

| | Stop-time rows | Heap after load | p95 query |
|---|---|---|---|
| Melbourne, no window | 18.1M | 242 MB | 44 ms |
| Melbourne, 30 days | 7.3M | 106 MB | 20 ms |
| Melbourne, 14 days | 4.9M | 82 MB | 14 ms |
| New York, no window | 10.0M | 155 MB | 32 ms |
| New York, 14 or 30 days | 7.9M | 124 MB | 29 ms |
| Melbourne train only, 14 days | 0.25M | 12 MB | 1 ms |
| New York rail only, 14 days | 2.1M | 37 MB | 5 ms |

Size depends on where the window starts: 30 days from 29 Dec 2026 gave
Melbourne 12.0M rows and 167 MB (whole-server peak 405 MB).

Whole server, both cities and the Sydney tracking datasets loaded, peak
resident memory: 596 MB without a window, 478 MB at 30 days, 441 MB at 14 days.
Flags: `-Xmx512m -XX:+UseSerialGC -XX:ActiveProcessorCount=1`; requests from
`scripts/region-load-check.sh`. Snapshots come from
`scripts/build-city-snapshots.sh`.
This was macOS, not a 1 GB Linux container; check there before relying on it.
Without a heap flag Java takes a quarter of the container's memory, which is
too little for both cities.

## Getting snapshots to the server (not built yet)

1. A weekly scheduled job downloads the zips and runs `routerBench` over the
   previous snapshot, which `SnapshotCheck` protects: a large loss of stops,
   routes or trips, or shorter coverage, keeps the old file and fails the job.
2. The job publishes `router-snapshot-{code}.bin` and a manifest with its
   sha256, the pattern `TrackDatasetStore` already uses.
3. The server downloads at start, verifies the hash and loads from local disk.

Download size caps for the job: 600 MB per zip and 3 GB per uncompressed file
(Melbourne's outer zip is 294 MB today; the largest MTA zip is 19 MB).

## Cost

- API calls: none per query. The weekly job makes 10 downloads (about 400 MB).
- Payload: the same `JourneyList` proto as other regions.
- Time to first content: one in-memory query, no upstream call.
- Loading, slow, failed, offline: unchanged; one new error, `date_not_covered`.
- Caching and retries: snapshots are cached on disk; a failed rebuild keeps the old one.
- Battery: no client change.
- Shared limits: none consumed.
