package app.krail.bff.router

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * GTFS times count from "noon minus 12 hours" of the service day, not from
 * local midnight. The two differ by an hour on the days clocks change.
 */
object ServiceDay {

    fun start(date: LocalDate, zone: ZoneId): Instant =
        date.atTime(12, 0).atZone(zone).toInstant().minus(12, ChronoUnit.HOURS)

    /**
     * Where the days D, D-1 and D+1 start, in seconds after D starts: the
     * order [RaptorRouter] scans them in. A day is 23 or 25 hours long when
     * the clocks change in it.
     */
    fun offsets(date: LocalDate, zone: ZoneId): IntArray {
        val today = start(date, zone)
        return longArrayOf(0, -1, 1)
            .map { (start(date.plusDays(it), zone).epochSecond - today.epochSecond).toInt() }
            .toIntArray()
    }
}
