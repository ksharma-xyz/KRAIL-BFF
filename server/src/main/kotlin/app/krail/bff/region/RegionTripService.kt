package app.krail.bff.region

import app.krail.bff.mapper.RegionJourneyListMapper
import app.krail.bff.proto.JourneyList
import app.krail.bff.router.Journey
import app.krail.bff.router.JourneyLeg
import app.krail.bff.router.RaptorRouter
import app.krail.bff.router.RouterModel
import app.krail.bff.router.RouterModelMeta
import app.krail.bff.router.ServiceDay
import app.krail.bff.router.toGtfsDate
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.BitSet

/**
 * Plans one region's journeys against an in-memory [RouterModel] and shapes
 * them into the JourneyList proto. No upstream API involved — every
 * [RegionRegistry] region publishes GTFS but no journey-planner API, so the
 * BFF computes routes itself. One instance per loaded region; the region
 * contributes only its timezone and public stop-id prefix (repo invariant:
 * the router core and this service are city-agnostic).
 *
 * The clock is injected (repo invariant): it only fills defaults when the
 * caller omits date/time, and feeds the card's "in X mins" text.
 */
class RegionTripService(
    private val model: RouterModel,
    private val zone: ZoneId,
    idPrefix: String,
    private val clock: () -> Instant = Instant::now,
) {
    constructor(
        model: RouterModel,
        spec: RegionSpec,
        clock: () -> Instant = Instant::now,
    ) : this(model, spec.zone, spec.idPrefix, clock)

    /**
     * Snapshot metadata. [RouterModelMeta.calendarStart]..[RouterModelMeta.calendarEnd]
     * (yyyymmdd) is the date window the loaded model has timetables for.
     */
    val meta: RouterModelMeta get() = model.meta

    private val router = RaptorRouter(model)

    /** Today in the region's timezone, the date used when a caller gives none. */
    fun today(): LocalDate = clock().atZone(zone).toLocalDate()

    /**
     * Whether the model has any timetable for [date]. Outside them an empty
     * plan means "unknown", so callers must say so instead of "no trips".
     */
    fun covers(date: LocalDate): Boolean {
        val day = date.toGtfsDate()
        return day in model.meta.calendarStart..model.meta.calendarEnd && model.meta.feeds.any { day in it }
    }

    /**
     * Product classes of the feeds with no timetable for [date]. When not
     * empty, a plan was made without those services and callers must say so:
     * a train answer must not read as if buses had been considered.
     */
    fun missingModes(date: LocalDate): List<Int> {
        val day = date.toGtfsDate()
        return model.meta.feeds.filter { day !in it }
            .flatMap { feed -> feed.routeTypes.map(RegionJourneyListMapper::productClass) }
            .distinct()
            .sorted()
    }

    private val prefix = idPrefix
    private val mapper = RegionJourneyListMapper(zone, idPrefix)

    /**
     * Stop names folded for search: diacritics stripped, lowercased. Built on
     * first search (Router Lab is dev tooling; production requests never pay
     * for it). Folding makes "Otahuhu" match "Ōtāhuhu" and "Andel" match
     * "Anděl" — macrons, umlauts and háčky all reduce the same way.
     */
    private val foldedNames: Array<String> by lazy {
        Array(model.stopNames.size) { foldForSearch(model.stopNames[it]) }
    }

    fun knowsStop(id: String): Boolean = model.stopsForId(id).isNotEmpty()

    /**
     * Diacritic-insensitive substring search over stop names. Linear scan,
     * ≤~50k names per region. Hits carry the modes and lines that call, which
     * tell apart two stops of the same name.
     */
    fun searchStops(query: String, limit: Int = 20): List<RegionStopHit> {
        val q = foldForSearch(query)
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<RegionStopHit>(limit)
        val names = foldedNames
        for (i in names.indices) {
            if (names[i].contains(q)) {
                val routes = routesAt(i)
                hits.add(
                    RegionStopHit(
                        id = "$prefix:${model.stopIds[i]}",
                        name = model.stopNames[i],
                        lat = model.stopLats[i],
                        lon = model.stopLons[i],
                        modes = routes.map { RegionJourneyListMapper.productClass(model.routeTypes[it]) }
                            .distinct().sorted(),
                        lines = routes.map(::lineName).distinct().sorted(),
                    )
                )
                if (hits.size >= limit) break
            }
        }
        return hits
    }

    /**
     * [date] is pre-parsed by the route (invalid calendar dates are a 400
     * there, never an exception here); [time] is validated HHmm. Both default
     * to "now" in the region's timezone.
     */
    fun planProto(originId: String, destinationId: String, date: LocalDate?, time: String?): JourneyList =
        planProto(listOf(originId), listOf(destinationId), date, time)

    /**
     * [plan] as the client's JourneyList. See it for the arguments and the
     * order of the journeys.
     */
    fun planProto(
        originIds: List<String>,
        destinationIds: List<String>,
        date: LocalDate?,
        time: String?,
    ): JourneyList {
        val plan = plan(originIds, destinationIds, date, time)
        return mapper.toProto(model, plan.journeys, plan.date, clock())
    }

    /**
     * Plans from any of [originIds] to any of [destinationIds], for a place
     * that is several stops. Unknown ids are ignored. Journeys are ordered by
     * arrival: the best for each number of changes, then other lines arriving
     * within [ALTERNATIVE_WINDOW_SECONDS] of the fastest.
     *
     * The router's own journeys, for callers that need walk durations:
     * [Journey.depSec] and [Journey.arrSec] include the walks at both ends,
     * which the JourneyList card times leave out.
     */
    fun plan(
        originIds: List<String>,
        destinationIds: List<String>,
        date: LocalDate?,
        time: String?,
    ): RegionPlan {
        val nowLocal = clock().atZone(zone)
        val queryDate = date ?: nowLocal.toLocalDate()
        val wallTime = time?.let { LocalTime.of(it.take(2).toInt(), it.drop(2).toInt()) }
            ?: nowLocal.toLocalTime()
        val start = ServiceDay.start(queryDate, zone)
        val sources = stopsFor(originIds)
        val targets = stopsFor(destinationIds)
        if (sources.isEmpty() || targets.isEmpty()) return RegionPlan(queryDate, start, emptyList())
        val depSec = (queryDate.atTime(wallTime).atZone(zone).toInstant().epochSecond - start.epochSecond).toInt()
        val offsets = ServiceDay.offsets(queryDate, zone)
        fun search(banned: BitSet?) =
            router.planStops(sources, targets, queryDate, depSec, dayOffsets = offsets, bannedRoutes = banned)
        // A walk-only journey has no boarding to show.
        val journeys = withAlternatives(search(null), ::search)
            .filter { journey -> journey.legs.any { it is JourneyLeg.Transit } }
        return RegionPlan(queryDate, start, journeys)
    }

    /** Names for the stop and route indices in a [plan]'s legs. */
    fun stopId(stop: Int): String = "$prefix:${model.stopIds[stop]}"

    fun stopName(stop: Int): String = model.stopNames[stop]

    fun lineName(route: Int): String =
        model.routeShortNames[route].ifBlank { model.routeLongNames[route] }

    /** KRAIL product class of a route (1 train, 2 metro, 5 bus, ...). */
    fun modeOf(route: Int): Int = RegionJourneyListMapper.productClass(model.routeTypes[route])

    /** Asks again without the fastest journey's lines, to surface the next way there. */
    private fun withAlternatives(found: List<Journey>, plan: (BitSet) -> List<Journey>): List<Journey> {
        val fastest = found.minByOrNull { it.arrSec } ?: return found
        val used = fastest.legs.filterIsInstance<JourneyLeg.Transit>().map { lineName(it.route) }.toSet()
        val banned = BitSet(model.routeIds.size)
        for (route in model.routeIds.indices) if (lineName(route) in used) banned.set(route)
        val others = plan(banned).filter { it.arrSec <= fastest.arrSec + ALTERNATIVE_WINDOW_SECONDS }
        return (found + others).distinctBy { it.legs }.sortedBy { it.arrSec }
    }

    private fun stopsFor(ids: List<String>): IntArray =
        ids.flatMap { model.stopsForId(it).asList() }.distinct().toIntArray()

    private fun routesAt(stop: Int): List<Int> =
        (model.stopAdjOffset[stop] until model.stopAdjOffset[stop + 1])
            .map { model.patternRoute[model.adjPattern[it]] }
            .distinct()

    companion object {
        /** Longest walk, straight line, to the first stop and from the last. */
        const val WALK_LIMIT_METERS: Double = RaptorRouter.WALK_LIMIT_METERS
        private const val ALTERNATIVE_WINDOW_SECONDS = 10 * 60
        private val COMBINING_MARKS = Regex("\\p{Mn}+")

        /** Unicode NFD fold: decompose, strip combining marks, lowercase. */
        fun foldForSearch(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD)
                .replace(COMBINING_MARKS, "")
                .lowercase()
    }
}

/**
 * Journeys for one query. Their times are seconds after [start], the start of
 * the service day on [date]; use [instantOf].
 */
class RegionPlan(val date: LocalDate, val start: Instant, val journeys: List<Journey>) {
    fun instantOf(sec: Int): Instant = start.plusSeconds(sec.toLong())
}

data class RegionStopHit(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    /** KRAIL product classes serving the stop (1 train, 4 light rail, 5 bus, ...). */
    val modes: List<Int> = emptyList(),
    val lines: List<String> = emptyList(),
)
