package parity

import io.zheref.bankai.core.parity.endOfDay
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Instant

class DateExtensionsTests {

    /**
     * Runs [block] with the JVM default zone pinned to [zoneId], so the result does not
     * depend on the machine running the test.
     *
     * The default zone is JVM-wide state: this class has to run serially. The build runs
     * tests that way today; if parallel execution is ever turned on, lock or isolate it.
     */
    private fun <T> withSystemDefaultZone(zoneId: String, block: () -> T): T {
        val previous = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zoneId))
        try {
            return block()
        } finally {
            java.util.TimeZone.setDefault(previous)
        }
    }

    @Test
    fun endOfDayUsesTheGivenZoneForBothDateAndConversion() {
        // Kathmandu is UTC+05:45 all year; Bogota (the pinned default) is UTC-05:00 all year.
        val kathmandu = TimeZone.of("Asia/Kathmandu")

        withSystemDefaultZone("America/Bogota") {
            assertNotEquals(TimeZone.currentSystemDefault(), kathmandu)
            assertNotEquals(TimeZone.UTC, kathmandu)

            // 12:00Z on 10 March is 17:45 on 10 March in Kathmandu.
            val noonUtc = Instant.parse("2026-03-10T12:00:00Z")

            val result = noonUtc.endOfDay(kathmandu)

            // 23:59:59 on 10 March in Kathmandu is 18:14:59Z.
            assertEquals(Instant.parse("2026-03-10T18:14:59Z"), result)
            assertEquals(
                LocalDateTime(2026, 3, 10, 23, 59, 59).toInstant(kathmandu),
                result
            )
        }
    }

    @Test
    fun endOfDayDefaultsToTheSystemZone() {
        withSystemDefaultZone("America/Bogota") {
            // 03:00Z on 10 March is 22:00 on 9 March in Bogota.
            val result = Instant.parse("2026-03-10T03:00:00Z").endOfDay()

            // 23:59:59 on 9 March in Bogota is 04:59:59Z on 10 March.
            assertEquals(Instant.parse("2026-03-10T04:59:59Z"), result)
        }
    }
}
