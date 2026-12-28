package app.krail.bff.region

import app.krail.bff.router.DateWindow
import app.krail.bff.router.GtfsFeed
import app.krail.bff.router.GtfsParser
import app.krail.bff.router.GtfsStation
import app.krail.bff.router.GtfsStop
import app.krail.bff.router.RouterModel
import app.krail.bff.router.RouterModelBuilder
import app.krail.bff.router.ZipGtfsSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ingest for every region in [RegionRegistry] that publishes plain GTFS zips:
 * usually one zip, several for New York (one per operator or borough).
 * Downloading is an offline pipeline concern, never done at request time.
 *
 * VIC is the exception (folder-of-zips bundle) and keeps its bespoke
 * `vic/VicGtfsIngest`.
 */
object RegionGtfsIngest {

    /** [path] is a single-zip region's zip itself, or the directory holding the region's zips. */
    fun resolveZips(spec: RegionSpec, path: Path): List<Path> {
        require(spec.feeds.isNotEmpty()) { "region '${spec.code}' has no GTFS zips" }
        val directory = Files.isDirectory(path)
        require(directory || spec.singleFeed) { "region '${spec.code}' needs the directory of its zips: $path" }
        return spec.feeds.map { feed ->
            val zip = if (directory) path.resolve(feed.zipName) else path
            require(Files.isRegularFile(zip)) { "missing GTFS zip: $zip" }
            zip
        }
    }

    /** All of the region's feeds. A missing zip fails the build rather than dropping an operator. */
    fun loadFeeds(spec: RegionSpec, path: Path, window: DateWindow? = null): List<GtfsFeed> =
        spec.feeds.zip(resolveZips(spec, path)) { feed, zip ->
            val parsed = GtfsParser.parseFeed(ZipGtfsSource(zip.fileName.toString().removeSuffix(".zip"), zip), window)
            feed.idNamespace?.let { parsed.withIdNamespace(it) } ?: parsed
        }

    fun buildModel(
        spec: RegionSpec,
        path: Path,
        builtAtEpochSec: Long = 0L,
        window: DateWindow? = null,
    ): RouterModel = RouterModelBuilder.build(
        feeds = loadFeeds(spec, path, window),
        sourceLabel = spec.sourceLabel,
        builtAtEpochSec = builtAtEpochSec,
        window = window,
    )

    // Operators number their stops independently (LIRR and Metro-North both
    // have a stop "1"), so unprefixed ids would resolve to unrelated places.
    private fun GtfsFeed.withIdNamespace(ns: String): GtfsFeed = GtfsFeed(
        namespace = namespace,
        stops = stops.map { s ->
            GtfsStop("$ns:${s.id}", s.name, s.lat, s.lon, s.parentStation?.let { "$ns:$it" })
        },
        stations = stations.map { GtfsStation("$ns:${it.id}", it.name) },
        routes = routes,
        trips = trips,
        serviceIds = serviceIds,
        services = services,
        stopTimes = stopTimes,
        transfers = transfers,
        changeSeconds = changeSeconds,
        continuations = continuations,
    )
}
