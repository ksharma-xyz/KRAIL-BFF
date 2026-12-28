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
in the window (plus a day either side). The model covers the dates **any** feed
has, narrowed to the window; a query outside them gets `422 date_not_covered`.
When only some feeds reach the date, the answer comes with
`X-Krail-Missing-Modes` (product classes) and
`RegionTripService.missingModes(date)`: New York's bus zips end months before
its subway, and a rail answer must say buses were not considered. The
`JourneyList` proto has no field for it, so a client that ignores the header
would not show it. A rebuild after a feed's calendar ends is accepted and
prints a `WARNING` naming the feed; trips lost while a feed's calendar still
runs keep the old snapshot and fail the build.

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

## Walking, change times and options

Measured on Melbourne and New York (76 trips, 29 Dec 2026):

| Change radius / end-walk limit | Sooner than 350/350 | Snapshot | Heap | p95 |
|---|---|---|---|---|
| 350 / 350 | - | 122 + 70 MB | 163 + 103 MB | 32, 22 ms |
| 350 / 600 | 2 trips, 4 and 20 min | same | same | same |
| 350 / 900 (chosen) | 3 trips, 7 to 20 min | same | same | 33, 22 ms |
| 600 / 900 | 1 more, 2 min | +4 MB | +5 MB | 34, 24 ms |
| 900 / 900 | 2 more minutes on 2 trips | +11 MB | +13 MB | 36, 23 ms |

Cards are ordered by arrival: the best journey for each number of changes, then
a second query without the fastest journey's lines adds other ways arriving
within 10 minutes of it. That doubles the query time.

The change rules cost little: of 76 trips, 8 had a change of a minute or less
before and 5 after (the rest the feeds allow). Seven arrive later, the largest
by 18 minutes on LIRR, whose feed asks 5 minutes at Jamaica unless the
connection is listed as guaranteed.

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
