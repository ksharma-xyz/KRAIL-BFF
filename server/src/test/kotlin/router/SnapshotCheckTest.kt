package app.krail.bff.router

import java.time.LocalDate
import kotlin.test.Test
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
}
