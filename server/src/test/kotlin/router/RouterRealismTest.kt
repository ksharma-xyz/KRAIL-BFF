package app.krail.bff.router

import app.krail.bff.region.RegionTripService
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RouterRealismTest {

    private val date = LocalDate.of(2026, 3, 2)

    /** t1 A to B arrives 08:10; t2 leaves B at 08:11; t3 leaves B at 08:20. */
    private fun feed(extra: Map<String, String> = emptyMap()) = GtfsParser.parseFeed(
        StringGtfsSource(
            "change",
            mapOf(
                "stops.txt" to "stop_id,stop_name,stop_lat,stop_lon\n" +
                    "A,A,-37.80,145.00\nB,B,-37.80,145.10\nC,C,-37.80,145.20\n" +
                    // 600 m from C: too far to change to, near enough to walk at the end.
                    "W,W,-37.8054,145.20",
                "routes.txt" to "route_id,route_short_name,route_type\n1,one,3\n2,two,3",
                "trips.txt" to "route_id,service_id,trip_id\n1,D,t1\n2,D,t2\n2,D,t3",
                "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n" +
                    "t1,08:00:00,08:00:00,A,1\nt1,08:10:00,08:10:00,B,2\n" +
                    "t2,08:11:00,08:11:00,B,1\nt2,08:21:00,08:21:00,C,2\n" +
                    "t3,08:20:00,08:20:00,B,1\nt3,08:30:00,08:30:00,C,2",
                "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday," +
                    "start_date,end_date\nD,1,1,1,1,1,1,1,20260301,20260331",
            ) + extra,
        ),
    )

    private fun plan(to: String, extra: Map<String, String> = emptyMap()): Journey {
        val model = RouterModelBuilder.build(listOf(feed(extra)), sourceLabel = "change")
        return RaptorRouter(model).plan("A", to, date, MiniNetworkFixture.sec(7, 59)).single()
    }

    private fun transfers(row: String) = mapOf(
        "transfers.txt" to "from_stop_id,to_stop_id,transfer_type,min_transfer_time,from_trip_id,to_trip_id\n$row",
    )

    @Test
    fun `a one minute change at the same stop is not offered`() {
        assertEquals(MiniNetworkFixture.sec(8, 30), plan("C").arrSec)
    }

    @Test
    fun `the feed's own change time for a stop wins`() {
        assertEquals(MiniNetworkFixture.sec(8, 21), plan("C", transfers("B,B,2,0,,")).arrSec)
    }

    @Test
    fun `a guaranteed or in-seat connection needs no change time`() {
        assertEquals(MiniNetworkFixture.sec(8, 21), plan("C", transfers("B,B,4,,t1,t2")).arrSec)
    }

    @Test
    fun `the last walk may be longer than a change between stops`() {
        val journey = plan("W")

        val walk = journey.legs.last() as JourneyLeg.Walk
        assertTrue(walk.durationSec > 8 * 60, "600 m with a detour: ${walk.durationSec}")
    }

    @Test
    fun `a plan carries the walks the cards leave out of their times`() {
        val service = RegionTripService(
            RouterModelBuilder.build(listOf(feed()), sourceLabel = "change"),
            ZoneId.of("UTC"),
            "X",
        )

        val plan = service.plan(listOf("A"), listOf("W"), date, "0759")
        val journey = plan.journeys.single()
        val walk = journey.legs.last() as JourneyLeg.Walk
        val ride = journey.legs.filterIsInstance<JourneyLeg.Transit>().last()

        assertEquals(ride.alightArrSec + walk.durationSec, journey.arrSec)
        assertEquals("X:W", service.stopId(walk.toStop))
        assertEquals("two", service.lineName(ride.route))
        assertEquals("2026-03-02T08:30:00Z", plan.instantOf(ride.alightArrSec).toString())
    }

    @Test
    fun `any of several origin and destination ids will do, and hits name their lines`() {
        val service = RegionTripService(
            RouterModelBuilder.build(listOf(feed()), sourceLabel = "change"),
            ZoneId.of("UTC"),
            "X",
        )

        val journeys = service.planProto(listOf("nope", "B"), listOf("C", "W"), date, "0800").journeys

        assertEquals("8:21am", journeys.first().destination_time)
        assertContentEquals(listOf("one", "two"), service.searchStops("B").single().lines)
        assertContentEquals(listOf(5), service.searchStops("B").single().modes)
    }
}
