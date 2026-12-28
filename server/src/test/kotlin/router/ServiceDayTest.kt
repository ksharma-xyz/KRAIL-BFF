package app.krail.bff.router

import app.krail.bff.region.RegionTripService
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ServiceDayTest {

    private val melbourne = ZoneId.of("Australia/Melbourne")
    private val newYork = ZoneId.of("America/New_York")

    @Test
    fun `days either side of a clock change are an hour shorter or longer`() {
        // Melbourne falls back on 4 April 2027; New York springs forward on 14 March.
        assertContentEquals(intArrayOf(0, -86_400, 86_400), ServiceDay.offsets(LocalDate.of(2027, 1, 12), melbourne))
        assertContentEquals(intArrayOf(0, -90_000, 86_400), ServiceDay.offsets(LocalDate.of(2027, 4, 4), melbourne))
        assertContentEquals(intArrayOf(0, -82_800, 86_400), ServiceDay.offsets(LocalDate.of(2027, 3, 14), newYork))
    }

    @Test
    fun `a morning trip on a clock change day keeps its timetabled time`() {
        // Runs every day; 8 March 2026 is when New York springs forward.
        val service = RegionTripService(MiniNetworkFixture.buildModel(), newYork, "X")

        val first = service.planProto("A", "C", LocalDate.of(2026, 3, 8), "0755").journeys.first()

        assertEquals("8:05am", first.origin_time)
        assertEquals("2026-03-08T12:05:00Z", first.origin_utc_date_time)
    }
}
