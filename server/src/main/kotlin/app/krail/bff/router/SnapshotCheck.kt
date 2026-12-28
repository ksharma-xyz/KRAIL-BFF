package app.krail.bff.router

import kotlin.math.abs

/**
 * Sanity check of a freshly built model against the one it would replace.
 * A truncated or half-published feed still parses, so without this a weekly
 * rebuild could quietly drop an operator.
 *
 * Trips a feed lost because its own calendar ended are expected: keeping the
 * old snapshot then would only let every other feed go stale. Those feeds are
 * reported by [warnings] and left out of the trip comparison.
 */
object SnapshotCheck {

    private const val MAX_STOP_OR_ROUTE_CHANGE = 0.20

    /** Daily trips swing more than stops: holidays and school terms move them. */
    private const val MAX_TRIP_DROP = 0.35

    /** Why [next] should not replace [previous]; empty when it looks sound. */
    fun problems(previous: RouterModel, next: RouterModel): List<String> = buildList {
        fun changed(name: String, was: Int, now: Int) {
            if (abs(now - was) > was * MAX_STOP_OR_ROUTE_CHANGE) add("$name went from $was to $now")
        }
        changed("stops", previous.stopCount, next.stopCount)
        changed("routes", previous.routeIds.size, next.routeIds.size)

        val ending = endingFeeds(next).map { it.name }.toSet()
        fun comparable(model: RouterModel) = model.meta.feeds.filter { it.name !in ending }
        val was = comparable(previous).sumOf { it.dailyTrips }
        val now = comparable(next).sumOf { it.dailyTrips }
        if (now < was * (1 - MAX_TRIP_DROP)) add("daily trips went from $was to $now")
        // A small feed can empty without moving the total much.
        val nowByName = next.meta.feeds.associateBy { it.name }
        for (feed in comparable(previous)) {
            val left = nowByName[feed.name]?.dailyTrips ?: 0
            if (feed.dailyTrips > 0 && left == 0) add("feed ${feed.name} lost all its trips")
        }

        if (next.meta.calendarStart > next.meta.calendarEnd) {
            add("no date is covered")
        } else if (next.meta.calendarEnd < previous.meta.calendarEnd) {
            add("coverage ends ${next.meta.calendarEnd}, before the previous ${previous.meta.calendarEnd}")
        }
    }

    /** Feeds that stop before [next] does; queries past their end lack them. */
    fun warnings(next: RouterModel): List<String> = endingFeeds(next).map {
        "feed ${it.name} ends ${it.end}: later dates are answered without it until it is republished"
    }

    private fun endingFeeds(model: RouterModel): List<FeedCoverage> =
        model.meta.feeds.filter { it.end < model.meta.calendarEnd }
}
