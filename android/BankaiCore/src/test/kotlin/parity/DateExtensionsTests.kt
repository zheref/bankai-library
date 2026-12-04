package parity

import io.zheref.bankai.core.parity.aDayOut
import io.zheref.bankai.core.parity.businessStartOfDay
import io.zheref.bankai.core.parity.digitalTime
import io.zheref.bankai.core.parity.endOfDay
import io.zheref.bankai.core.parity.hoursUponDay
import io.zheref.bankai.core.parity.isWithinLast
import io.zheref.bankai.core.parity.isWithinNext
import io.zheref.bankai.core.parity.minutesUponDay
import io.zheref.bankai.core.parity.oneDayOut
import io.zheref.bankai.core.parity.startOfDay
import io.zheref.bankai.core.parity.todayAt
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DateExtensionsTests {

    // UTC-5 all year (no daylight saving), so local wall-clock values are stable.
    private val bogota = TimeZone.of("America/Bogota")
    private val afternoon = LocalDateTime(2024, 9, 1, 13, 30, 15).toInstant(bogota)

    private fun fixedClock(now: Instant) = object : Clock {
        override fun now(): Instant = now
    }

    @Test
    fun testTodayAtBuildsATimeOfTodayInTheZone() {
        val time = Instant.todayAt(8, 15, 5, bogota, fixedClock(afternoon))

        assertEquals(LocalDateTime(2024, 9, 1, 8, 15, 5), time.toLocalDateTime(bogota))
        assertEquals(
            LocalDateTime(2024, 9, 1, 8, 15, 0),
            Instant.todayAt(8, 15, timeZone = bogota, clock = fixedClock(afternoon)).toLocalDateTime(bogota)
        )
    }

    @Test
    fun testTodayAtUsesTheZonesDateNotUtcs() {
        // 2024-09-02 02:00 UTC is still 2024-09-01 in Bogotá.
        val lateEvening = LocalDateTime(2024, 9, 2, 2, 0, 0).toInstant(TimeZone.UTC)

        assertEquals(
            LocalDateTime(2024, 9, 1, 9, 0, 0),
            Instant.todayAt(9, 0, timeZone = bogota, clock = fixedClock(lateEvening)).toLocalDateTime(bogota)
        )
    }

    @Test
    fun testDayBoundaries() {
        assertEquals(LocalDateTime(2024, 9, 1, 0, 0, 0), afternoon.startOfDay(bogota).toLocalDateTime(bogota))
        assertEquals(LocalDateTime(2024, 9, 1, 9, 0, 0), afternoon.businessStartOfDay(bogota).toLocalDateTime(bogota))
    }

    @Test
    fun testTimeUponDay() {
        assertEquals(13.5, afternoon.hoursUponDay(bogota))
        assertEquals(810, afternoon.minutesUponDay(bogota))
        assertEquals("13:30", afternoon.digitalTime(timeZone = bogota))
        assertEquals("13:30:15", afternoon.digitalTime(includingSeconds = true, timeZone = bogota))
        assertEquals("08:05", LocalDateTime(2024, 9, 1, 8, 5, 3).toInstant(bogota).digitalTime(timeZone = bogota))
    }

    @Test
    fun testOneDayOutIsTwentyFourHoursLater() {
        assertEquals(1.days, afternoon.oneDayOut - afternoon)
        assertEquals(afternoon.aDayOut, afternoon.oneDayOut)
    }

    @Test
    fun testIsWithinLast() {
        val clock = fixedClock(afternoon)

        assertTrue((afternoon - 30.seconds).isWithinLast(1.minutes, clock))
        assertFalse((afternoon - 2.minutes).isWithinLast(1.minutes, clock))
        assertFalse((afternoon - 1.minutes).isWithinLast(1.minutes, clock))
        assertTrue((afternoon + 1.hours).isWithinLast(1.minutes, clock))
    }

    @Test
    fun testIsWithinNext() {
        val clock = fixedClock(afternoon)

        assertTrue((afternoon + 30.seconds).isWithinNext(1.minutes, clock))
        assertFalse((afternoon + 2.minutes).isWithinNext(1.minutes, clock))
        assertTrue((afternoon - 1.hours).isWithinNext(1.minutes, clock))
    }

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
