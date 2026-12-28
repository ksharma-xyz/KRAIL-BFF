package app.krail.bff.tools

import app.krail.bff.region.RegionGtfsIngest
import app.krail.bff.region.RegionRegistry
import app.krail.bff.router.DateWindow
import app.krail.bff.router.RaptorRouter
import app.krail.bff.router.RouterModel
import app.krail.bff.router.RouterSnapshot
import app.krail.bff.router.SnapshotCheck
import app.krail.bff.vic.VicGtfsIngest
import java.nio.file.Files
import java.nio.file.Path
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Random

/**
 * Offline benchmark for the journey-planning core. Manual tooling, same
 * spirit as BuildStopsDataset — not part of the serving path.
 *
 * Usage: routerBench <gtfsPath> [snapshotPath] [foldersCsv] [dateIso] [region] [windowStartIso] [windowDays]
 *   gtfsPath     vic: directory containing <folder>/google_transit.zip
 *                single-feed regions: the region's GTFS zip, or a directory
 *                containing it under its published name
 *   snapshotPath output snapshot file (default <gtfsPath>/router-snapshot.bin,
 *                other regions: router-snapshot-<code>.bin)
 *   foldersCsv   vic only: folders to ingest (default 2,3,4,11)
 *   dateIso      query date (default: first Tuesday inside the dataset calendar)
 *   region       vic (default) or any single-feed RegionRegistry code
 *                (qld, akl, wlg, bos, ber, prg, nyc)
 *   windowStartIso, windowDays  keep only service in this window (default
 *                14 days; no window when the start is blank)
 */
fun main(args: Array<String>) {
    require(args.isNotEmpty()) { "usage: routerBench <gtfsPath> [snapshotPath] [foldersCsv] [dateIso] [region]" }
    fun arg(i: Int): String? = args.getOrNull(i)?.takeIf { it.isNotBlank() }
    val gtfsPath = Path.of(args[0])
    val region = arg(4)?.lowercase() ?: "vic"
    val spec = RegionRegistry.byCode(region)
        ?: error("unknown region '$region' (${RegionRegistry.all.joinToString("|") { it.code }})")
    // A bare relative zip argument has a null parent — snapshot lands in cwd.
    val snapshotDir = if (Files.isDirectory(gtfsPath)) gtfsPath else (gtfsPath.parent ?: Path.of("."))
    val snapshotPath = arg(1)?.let { Path.of(it) } ?: when (region) {
        "vic" -> snapshotDir.resolve("router-snapshot.bin") // historical name, pre-registry
        else -> snapshotDir.resolve(spec.snapshotFileName)
    }
    val folders = arg(2)?.split(",") ?: VicGtfsIngest.METRO_FOLDERS

    val window = arg(5)?.let {
        DateWindow.starting(LocalDate.parse(it, DateTimeFormatter.ISO_DATE), arg(6)?.toInt() ?: 14)
    }

    val buildStart = System.nanoTime()
    var model: RouterModel? = if (region == "vic") {
        VicGtfsIngest.buildModel(gtfsPath, folders, System.currentTimeMillis() / 1000, window)
    } else {
        RegionGtfsIngest.buildModel(spec, gtfsPath, System.currentTimeMillis() / 1000, window)
    }
    val buildMs = (System.nanoTime() - buildStart) / 1_000_000
    printStats(model!!, buildMs)

    // A rebuild over an existing snapshot keeps the old one when the new one
    // looks wrong. Delete the old file to accept a real change.
    if (Files.exists(snapshotPath)) {
        val previous = runCatching { RouterSnapshot.read(snapshotPath) }.getOrNull()
        val problems = previous?.let { SnapshotCheck.problems(it, model!!) }.orEmpty()
        check(problems.isEmpty()) { "kept the previous snapshot $snapshotPath: ${problems.joinToString("; ")}" }
    }

    SnapshotCheck.warnings(model!!).forEach { println("WARNING: $it") }

    val writeStart = System.nanoTime()
    RouterSnapshot.write(model, snapshotPath)
    val writeMs = (System.nanoTime() - writeStart) / 1_000_000
    val snapshotBytes = Files.size(snapshotPath)
    println("snapshot write: ${writeMs}ms, ${snapshotBytes / 1_048_576}MB ($snapshotPath)")

    // Drop the built model so heap measurement sees only the loaded one.
    model = null
    forceGc()
    val loadStart = System.nanoTime()
    val loaded = RouterSnapshot.read(snapshotPath)
    val loadMs = (System.nanoTime() - loadStart) / 1_000_000
    forceGc()
    val heapUsedMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1_048_576
    println("snapshot load: ${loadMs}ms; heap after load+GC: ${heapUsedMb}MB (approximate — JVM heap measurement)")

    val date = arg(3)?.let { LocalDate.parse(it, DateTimeFormatter.ISO_DATE) } ?: defaultQueryDate(loaded)
    println("query date: $date (dataset calendar ${loaded.meta.calendarStart}..${loaded.meta.calendarEnd})")

    runQueries(loaded, date, region)
}

private fun printStats(model: RouterModel, buildMs: Long) {
    var noPickup = 0
    var noDropOff = 0
    for (f in model.stopTimeFlags) {
        val v = f.toInt()
        if (v and app.krail.bff.router.STOP_TIME_NO_PICKUP != 0) noPickup++
        if (v and app.krail.bff.router.STOP_TIME_NO_DROP_OFF != 0) noDropOff++
    }
    println(
        "model build: ${buildMs}ms — stops=${model.stopCount} routes=${model.routeIds.size} " +
            "patterns=${model.patternCount} (nonFifoPositions=${model.patternFifo.count { !it }}/${model.patternFifo.size}) " +
            "trips=${model.tripCount} stopTimes=${model.arrivals.size} " +
            "transfers=${model.transferTarget.size} services=${model.services.size} " +
            "restricted(noPickup=$noPickup noDropOff=$noDropOff)"
    )
}

private fun defaultQueryDate(model: RouterModel): LocalDate {
    val start = model.meta.calendarStart
    var date = LocalDate.of(start / 10000, start / 100 % 100, start % 100)
    while (date.dayOfWeek != DayOfWeek.TUESDAY) date = date.plusDays(1)
    return date
}

private fun runQueries(model: RouterModel, date: LocalDate, region: String) {
    val router = RaptorRouter(model)

    // Canonical pairs live in the region's spec: real interchanges a human can
    // sanity-check against published timetables. Skipped when absent.
    val canonical = RegionRegistry.byCode(region)?.canonicalPairs.orEmpty()
        .map { Triple(it.label, it.fromId, it.toId) }
    for ((label, from, to) in canonical) {
        if (model.stopsForId(from).isEmpty() || model.stopsForId(to).isEmpty()) {
            println("canonical [$label]: skipped (stop ids not in this dataset)")
            continue
        }
        val start = System.nanoTime()
        val journeys = router.plan(from, to, date, 8 * 3600 + 30 * 60)
        val us = (System.nanoTime() - start) / 1000
        val summary = journeys.joinToString(" | ") { j ->
            "dep=${hhmm(j.depSec)} arr=${hhmm(j.arrSec)} transfers=${j.transfers} legs=${j.legs.size}"
        }
        println("canonical [$label]: ${us}us, ${journeys.size} journeys: $summary")
    }

    // Random reachable stop pairs, seeded for reproducibility.
    val rnd = Random(42)
    fun randomStop() = rnd.nextInt(model.stopCount)
    repeat(50) { // warmup
        router.planStops(intArrayOf(randomStop()), intArrayOf(randomStop()), date, 8 * 3600)
    }
    val latenciesUs = ArrayList<Long>(200)
    var reachable = 0
    var attempts = 0
    while (reachable < 200 && attempts < 2000) {
        attempts++
        val from = intArrayOf(randomStop())
        val to = intArrayOf(randomStop())
        val depSec = (6 + rnd.nextInt(16)) * 3600 + rnd.nextInt(60) * 60
        val start = System.nanoTime()
        val journeys = router.planStops(from, to, date, depSec)
        val us = (System.nanoTime() - start) / 1000
        if (journeys.isNotEmpty()) {
            reachable++
            latenciesUs.add(us)
        }
    }
    if (latenciesUs.isEmpty()) {
        println("random pairs: none reachable in $attempts attempts — check folder set")
        return
    }
    latenciesUs.sort()
    fun pct(p: Double): Long = latenciesUs[((latenciesUs.size - 1) * p).toInt()]
    println(
        "random pairs: $reachable reachable of $attempts attempts; latency " +
            "p50=${pct(0.50) / 1000.0}ms p95=${pct(0.95) / 1000.0}ms " +
            "p99=${pct(0.99) / 1000.0}ms max=${latenciesUs.last() / 1000.0}ms"
    )
}

private fun hhmm(sec: Int): String = "%02d:%02d".format(sec / 3600, sec % 3600 / 60)

private fun forceGc() {
    repeat(3) {
        System.gc()
        Thread.sleep(100)
    }
}
