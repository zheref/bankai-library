package parity

import io.zheref.bankai.core.parity.aDayOut
import io.zheref.bankai.core.parity.businessStartOfDay
import io.zheref.bankai.core.parity.digitalTime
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

}
