package app.krail.bff.router

import app.krail.bff.region.RegionTripService
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DateWindowTest {

    private fun build(window: DateWindow?) = RouterModelBuilder.build(
        listOf(GtfsParser.parseFeed(MiniNetworkFixture.source(), window)),
        sourceLabel = "mini",
        window = window,
    )

    @Test
    fun `a window drops trips that never run in it and narrows the covered dates`() {
        // Monday 2 to Friday 6 March; the XMAS service only runs on the 15th.
        val model = build(DateWindow.starting(LocalDate.of(2026, 3, 2), 5))

        assertFalse("rh-1" in model.tripIds)
        assertTrue("r1-1" in model.tripIds)
        // The day either side stays loaded: Saturday the 7th follows the window.
        assertTrue("rs-1" in model.tripIds)
        assertEquals(20260302, model.meta.calendarStart)
        assertEquals(20260306, model.meta.calendarEnd)
    }

    @Test
    fun `past the end of one feed the others still answer and name what is missing`() {
        fun feed(namespace: String, routeType: Int, end: String) = GtfsParser.parseFeed(
            StringGtfsSource(
                namespace,
                mapOf(
                    "stops.txt" to "stop_id,stop_name,stop_lat,stop_lon\nS,S,1.0,1.0",
                    "routes.txt" to "route_id,route_type\nR,$routeType",
                    "trips.txt" to "route_id,service_id,trip_id\nR,A,t",
                    "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n",
                    "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday," +
                        "start_date,end_date\nA,1,1,1,1,1,1,1,20260101,$end",
                ),
            ),
        )
        val model = RouterModelBuilder.build(
            listOf(feed("subway", 1, "20260531"), feed("bus", 3, "20260102")),
            sourceLabel = "two",
        )
        val service = RegionTripService(model, ZoneId.of("UTC"), "X")

        assertEquals(20260531, model.meta.calendarEnd)
        assertEquals(emptyList(), service.missingModes(LocalDate.of(2026, 1, 2)))
        assertTrue(service.covers(LocalDate.of(2026, 1, 3)))
        assertEquals(listOf(5), service.missingModes(LocalDate.of(2026, 1, 3)))
        assertFalse(service.covers(LocalDate.of(2026, 6, 1)))
    }
}
