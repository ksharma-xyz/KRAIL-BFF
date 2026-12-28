package app.krail.bff.region

import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Several operators' zips merged into one region, as New York is. */
@OptIn(ExperimentalPathApi::class)
class RegionGtfsIngestTest {

    private val spec = RegionSpec(
        code = "two",
        displayName = "Two operators",
        zone = ZoneId.of("UTC"),
        idPrefix = "TWO",
        sourceLabel = "two",
        feeds = listOf(RegionFeed("rail.zip", "rail"), RegionFeed("bus.zip", "bus")),
    )

    @Test
    fun `a feed's change times survive the id namespace`() {
        val dir = Files.createTempDirectory("ingest")
        try {
            writeZip(dir.resolve("rail.zip"), lat = 10.0, "from_stop_id,to_stop_id,transfer_type,min_transfer_time\n2,2,2,300")
            writeZip(dir.resolve("bus.zip"), lat = 20.0)

            val model = RegionGtfsIngest.buildModel(spec, dir)

            assertEquals(300, model.stopChangeSeconds[model.stopsForId("rail:2").single()])
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun writeZip(path: Path, lat: Double, transfers: String? = null) {
        val files = listOfNotNull(transfers?.let { "transfers.txt" to it }).toMap() + mapOf(
            "stops.txt" to "stop_id,stop_name,stop_lat,stop_lon\n1,One,$lat,1.0\n2,Two,${lat + 0.1},1.0",
            "routes.txt" to "route_id,route_type\nR,3",
            "trips.txt" to "route_id,service_id,trip_id\nR,A,t",
            "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n" +
                "t,08:00:00,08:00:00,1,1\nt,08:10:00,08:10:00,2,2",
            "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday," +
                "start_date,end_date\nA,1,1,1,1,1,1,1,20260301,20260331",
        )
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            for ((name, body) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
    }

    @Test
    fun `stops with the same number in two feeds stay separate`() {
        val dir = Files.createTempDirectory("ingest")
        try {
            writeZip(dir.resolve("rail.zip"), lat = 10.0)
            writeZip(dir.resolve("bus.zip"), lat = 20.0)

            val model = RegionGtfsIngest.buildModel(spec, dir)

            assertEquals(4, model.stopCount)
            assertEquals(10.0, model.stopLats[model.stopsForId("rail:1").single()])
            assertEquals(20.0, model.stopLats[model.stopsForId("bus:1").single()])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a missing zip fails the build`() {
        val dir = Files.createTempDirectory("ingest")
        try {
            writeZip(dir.resolve("rail.zip"), lat = 10.0)
            assertFailsWith<IllegalArgumentException> { RegionGtfsIngest.buildModel(spec, dir) }
        } finally {
            dir.deleteRecursively()
        }
    }
}
