package app.krail.bff.router

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SnapshotCheckTest {

    private val full = MiniNetworkFixture.buildModel()

    @Test
    fun `the same data passes`() {
        assertTrue(SnapshotCheck.problems(full, MiniNetworkFixture.buildModel()).isEmpty())
    }

    @Test
    fun `losing trips and coverage is reported`() {
        // Sunday 8 March only: most services are dropped and coverage shrinks.
        val window = DateWindow.starting(LocalDate.of(2026, 3, 8), 1)
        val narrow = RouterModelBuilder.build(
            listOf(GtfsParser.parseFeed(MiniNetworkFixture.source(), window)),
            sourceLabel = "mini",
            window = window,
        )

        val problems = SnapshotCheck.problems(full, narrow)

        assertTrue(problems.any { it.startsWith("coverage ends") }, problems.toString())
    }

    /** A rail feed running to May and a bus feed with [busTrips] trips running to [busEnd]. */
    private fun twoFeeds(from: LocalDate, busTrips: Int = 10, busEnd: String = "20260102"): RouterModel {
        val window = DateWindow.starting(from, 30)
        fun feed(name: String, type: Int, trips: Int, end: String) = GtfsParser.parseFeed(
            StringGtfsSource(
                name,
                mapOf(
                    "stops.txt" to "stop_id,stop_name,stop_lat,stop_lon\nA,A,1.0,1.0\nB,B,1.1,1.0",
                    "routes.txt" to "route_id,route_type\nR,$type",
                    "trips.txt" to "route_id,service_id,trip_id\n" +
                        (1..trips).joinToString("\n") { "R,D,$name$it" },
                    "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n" +
                        (1..trips).joinToString("\n") {
                            "$name$it,08:00:00,08:00:00,A,1\n$name$it,08:10:00,08:10:00,B,2"
                        },
                    "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday," +
                        "start_date,end_date\nD,1,1,1,1,1,1,1,20251201,$end",
                ),
            ),
            window,
        )
        return RouterModelBuilder.build(
            listOf(feed("rail", 2, 10, "20260531"), feed("bus", 3, busTrips, busEnd)),
            sourceLabel = "two",
            window = window,
        )
    }

    @Test
    fun `trips lost because a feed's calendar ended are accepted with a warning`() {
        val previous = twoFeeds(from = LocalDate.of(2025, 12, 20))
        // Every bus service is over, so the window drops all its trips.
        val next = twoFeeds(from = LocalDate.of(2026, 1, 10))

        assertEquals(emptyList(), SnapshotCheck.problems(previous, next))
        assertTrue(SnapshotCheck.warnings(next).single().startsWith("feed bus ends 20260102"))
    }

    @Test
    fun `trips lost while the feed's calendar still runs keep the old snapshot`() {
        val from = LocalDate.of(2026, 1, 10)
        val previous = twoFeeds(from, busEnd = "20260531")
        val next = twoFeeds(from, busTrips = 1, busEnd = "20260531")

        assertEquals(listOf("daily trips went from 20 to 11"), SnapshotCheck.problems(previous, next))
        assertEquals(emptyList(), SnapshotCheck.warnings(next))
    }
}
