package app.krail.bff.router

import java.time.LocalDate

/**
 * The query dates a model is built to answer, both ends inclusive. A build
 * with a window keeps only trips whose service runs inside it (plus the day
 * either side, which the router scans for after-midnight and next-day trips).
 * Timetables repeat heavily across date-bounded services, so this is the main
 * lever on memory for the large feeds.
 */
data class DateWindow(val from: LocalDate, val to: LocalDate) {
    init {
        require(!to.isBefore(from)) { "date window ends before it starts: $from..$to" }
    }

    /** True when [service] runs on any day the router would scan for this window. */
    fun uses(service: ServiceCalendar): Boolean =
        generateSequence(from.minusDays(1)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to.plusDays(1)) }
            .any(service::activeOn)

    companion object {
        /** [days] query dates starting at [from]. */
        fun starting(from: LocalDate, days: Int): DateWindow = DateWindow(from, from.plusDays(days - 1L))
    }
}
