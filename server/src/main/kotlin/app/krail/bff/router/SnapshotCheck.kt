package app.krail.bff.router

import kotlin.math.abs

/**
 * Sanity check of a freshly built model against the one it would replace.
 * A truncated or half-published feed still parses, so without this a weekly
 * rebuild could quietly drop an operator.
 */
object SnapshotCheck {

    private const val MAX_STOP_OR_ROUTE_CHANGE = 0.20

    /** Trips swing more than stops: holidays and school terms move them. */
    private const val MAX_TRIP_DROP = 0.35

    /** Why [next] should not replace [previous]; empty when it looks sound. */
    fun problems(previous: RouterModel, next: RouterModel): List<String> = buildList {
        fun changed(name: String, was: Int, now: Int) {
            if (abs(now - was) > was * MAX_STOP_OR_ROUTE_CHANGE) add("$name went from $was to $now")
        }
        changed("stops", previous.stopCount, next.stopCount)
        changed("routes", previous.routeIds.size, next.routeIds.size)
        if (next.tripCount < previous.tripCount * (1 - MAX_TRIP_DROP)) {
            add("trips went from ${previous.tripCount} to ${next.tripCount}")
        }
        if (next.meta.calendarStart > next.meta.calendarEnd) {
            add("no date is covered by every feed")
        } else if (next.meta.calendarEnd < previous.meta.calendarEnd) {
            add("coverage ends ${next.meta.calendarEnd}, before the previous ${previous.meta.calendarEnd}")
        }
    }
}
