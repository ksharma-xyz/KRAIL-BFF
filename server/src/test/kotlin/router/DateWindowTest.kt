package app.krail.bff.router

import java.time.LocalDate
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
    fun `covered dates are those every feed has`() {
        fun feed(namespace: String, start: String, end: String) = GtfsParser.parseFeed(
            StringGtfsSource(
                namespace,
                mapOf(
                    "stops.txt" to "stop_id,stop_name,stop_lat,stop_lon\nS,S,1.0,1.0",
                    "routes.txt" to "route_id,route_type\nR,3",
                    "trips.txt" to "route_id,service_id,trip_id\nR,A,t",
                    "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n",
                    "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday," +
                        "start_date,end_date\nA,1,1,1,1,1,1,1,$start,$end",
                ),
            ),
        )

        val model = RouterModelBuilder.build(
            listOf(feed("rail", "20260101", "20260531"), feed("bus", "20260201", "20260228")),
            sourceLabel = "two",
        )

        assertEquals(20260201, model.meta.calendarStart)
        assertEquals(20260228, model.meta.calendarEnd)
    }
}
