package parity

import io.zheref.bankai.core.parity.CalendarUnit
import io.zheref.bankai.core.parity.digitalDuration
import io.zheref.bankai.core.parity.inWhole
import io.zheref.bankai.core.parity.readable
import io.zheref.bankai.core.utils.minutes
import io.zheref.bankai.core.utils.months
import io.zheref.bankai.core.utils.seconds
import io.zheref.bankai.core.utils.weeks
import io.zheref.bankai.core.utils.years
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.DurationUnit
import kotlin.time.toDuration

class DurationExtensionsTests {

    @Test
    fun testCalendarBuilders() {
        assertEquals(7.days, 1.weeks)
        assertEquals(30.days, 1.months)
        assertEquals(365.days, 1.years)
        assertEquals(140.days, 20.weeks)
    }

    // Ported from StandardExtensionsTests.swift.
    @Test
    fun testReadableMatchesTheSwiftTable() {
        assertEquals("1 minute", 1.minutes.readable())
        assertEquals("10 minutes", 10.minutes.readable())
        assertEquals("1 hour", 1.hours.readable())
        assertEquals("10 hours", 10.hours.readable())
        assertEquals("1 day", 1.days.readable())
        assertEquals("1 month", 30.days.readable())
        assertEquals("1 week", 1.weeks.readable())
        assertEquals("4 months", 20.weeks.readable())
    }

    @Test
    fun testReadableSecondsYearsForcedUnitAndAbbreviations() {
        assertEquals("42 seconds", 42.seconds.readable())
        assertEquals("1 second", 1500.milliseconds.readable())
        assertEquals("2 years", 2.years.readable())
        assertEquals("180 minutes", 3.hours.readable(unit = CalendarUnit.MINUTE))
        assertEquals("5min", 5.minutes.readable(abbreviated = true))
        assertEquals("1sec", 1.seconds.readable(abbreviated = true))
        assertEquals("3h", 3.hours.readable(abbreviated = true))
        assertEquals("2wk.", 2.weeks.readable(abbreviated = true))
        assertEquals("2mo.", 2.months.readable(abbreviated = true))
        assertEquals("1yr.", 1.years.readable(abbreviated = true))
    }

    // Swift reads "0 second"; the TypeScript port fixed the plural rule, and so does this one.
    @Test
    fun testReadablePluralisesZero() {
        assertEquals("0 seconds", 0.seconds.readable())
        assertEquals("0 days", 3.hours.readable(unit = CalendarUnit.DAY))
    }

    // Swift reads "0 months" for 28-29 days and "0 years" for 360-364 days.
    @Test
    fun testReadableNeverReadsZeroMonthsOrYearsAtTheBucketEdges() {
        assertEquals("4 weeks", 28.days.readable())
        assertEquals("4 weeks", 29.days.readable())
        assertEquals("1 month", 30.days.readable())
        assertEquals("12 months", 362.days.readable())
        assertEquals("1 year", 365.days.readable())
    }

    @Test
    fun testInWholeRoundsDown() {
        assertEquals(1L, 60.minutes.inWhole(CalendarUnit.HOUR))
        assertEquals(0L, 59.minutes.inWhole(CalendarUnit.HOUR))
        assertEquals(4L, 29.days.inWhole(CalendarUnit.WEEK))
        assertEquals(12L, 362.days.inWhole(CalendarUnit.MONTH))
        assertEquals(-2L, (-1500).milliseconds.inWhole(CalendarUnit.SECOND))
    }

    // Floors at nanosecond precision, as the TypeScript convert() floors: a fraction below
    // a unit boundary, however small, counts down to the next unit.
    @Test
    fun testInWholeFloorsSubMillisecondNegativeFractions() {
        assertEquals(-1L, (-1).nanoseconds.inWhole(CalendarUnit.SECOND))
        assertEquals(-1L, (-999_999).nanoseconds.inWhole(CalendarUnit.SECOND))
        assertEquals(-1L, (-1).seconds.inWhole(CalendarUnit.SECOND)) // on the boundary
        assertEquals(-2L, ((-1).seconds - 1.nanoseconds).inWhole(CalendarUnit.SECOND))
        assertEquals(-1L, (-1).nanoseconds.inWhole(CalendarUnit.WEEK))
        assertEquals(-1L, (-1).hours.inWhole(CalendarUnit.HOUR))
        assertEquals(-2L, ((-1).hours - 1.nanoseconds).inWhole(CalendarUnit.HOUR))
        assertEquals(-1L, ((-1).hours + 1.nanoseconds).inWhole(CalendarUnit.HOUR))
        assertEquals(0L, (-0.0).asSeconds().inWhole(CalendarUnit.SECOND))
    }

    @Test
    fun testInWholeFloorsPositiveDurationsAtTheBoundaries() {
        assertEquals(0L, 1.nanoseconds.inWhole(CalendarUnit.SECOND))
        assertEquals(0L, (1.seconds - 1.nanoseconds).inWhole(CalendarUnit.SECOND))
        assertEquals(1L, 1.seconds.inWhole(CalendarUnit.SECOND))
        assertEquals(1L, (1.seconds + 1.nanoseconds).inWhole(CalendarUnit.SECOND))
        assertEquals(0L, (1.days - 1.nanoseconds).inWhole(CalendarUnit.DAY))
        assertEquals(1L, 1.days.inWhole(CalendarUnit.DAY))
    }

    // Past about 146 years a Duration keeps milliseconds, not nanoseconds; the floor stays
    // exact there, and an infinite duration saturates as the standard inWhole… properties do.
    @Test
    fun testInWholeOfLargeAndInfiniteDurations() {
        assertEquals(300L, 300.years.inWhole(CalendarUnit.YEAR))
        assertEquals(-300L, (-300).years.inWhole(CalendarUnit.YEAR))
        assertEquals(-301L, ((-300).years - 1.milliseconds).inWhole(CalendarUnit.YEAR))
        assertEquals(299L, (300.years - 1.milliseconds).inWhole(CalendarUnit.YEAR))
        assertEquals(Long.MAX_VALUE, Duration.INFINITE.inWhole(CalendarUnit.SECOND))
        assertEquals(Long.MIN_VALUE, (-Duration.INFINITE).inWhole(CalendarUnit.YEAR))
    }

    // readable and digitalDuration read the absolute value, so flooring a negative inWhole
    // does not move them: they still round toward zero.
    @Test
    fun testReadingsOfSubMillisecondNegativeDurationsRoundTowardZero() {
        assertEquals("0 seconds", (-1).nanoseconds.readable())
        assertEquals("0sec", (-1).nanoseconds.readable(abbreviated = true))
        assertEquals("-1 second", ((-1).seconds - 1.nanoseconds).readable())
        assertEquals("-1 hour", ((-1).hours - 1.nanoseconds).readable())
        assertEquals("00:00", (-1).nanoseconds.digitalDuration())
        assertEquals("-00:01", ((-1).seconds - 1.nanoseconds).digitalDuration())
    }

    @Test
    fun testDigitalDuration() {
        assertEquals("01:05", 65.seconds.digitalDuration())
        assertEquals("00:00", 0.seconds.digitalDuration())
        assertEquals("02:02", (2.hours + 125.seconds).digitalDuration())
        assertEquals("02:02:05", (2.hours + 125.seconds).digitalDuration(includingSeconds = true))
        assertEquals("59:59", (1.hours - 1.seconds).digitalDuration(includingSeconds = true))
    }

    // Ported from js/test/core.test.ts: a sign before the clock of the absolute value.
    @Test
    fun testDigitalDurationOfANegativeDuration() {
        assertEquals("-01:05", (-65).seconds.digitalDuration())
        assertEquals("-00:59", (-59.9).asSeconds().digitalDuration())
        assertEquals("-02:02", (-(2.hours + 125.seconds)).digitalDuration())
        assertEquals("-02:02:05", (-(2.hours + 125.seconds)).digitalDuration(includingSeconds = true))
        assertEquals("00:00", (-0.4).asSeconds().digitalDuration()) // nothing left to sign
        assertEquals("00:00", (-0.0).asSeconds().digitalDuration())
    }

    // Ported from js/test/core.test.ts: a sign before the reading of the absolute value.
    @Test
    fun testReadableOfANegativeDuration() {
        assertEquals("-1 second", (-1).seconds.readable())
        assertEquals("-42 seconds", (-42).seconds.readable())
        assertEquals("-1 minute", (-65).seconds.readable())
        assertEquals("-4 months", (-20).weeks.readable())
        assertEquals("-180 minutes", (-3).hours.readable(unit = CalendarUnit.MINUTE))
        assertEquals("-1 minute", (-90).seconds.readable(unit = CalendarUnit.MINUTE)) // rounded toward zero
        assertEquals("-5min", (-5).minutes.readable(abbreviated = true))
        assertEquals("0 seconds", (-0.5).asSeconds().readable()) // nothing left to sign
        assertEquals("0 seconds", (-0.0).asSeconds().readable())
    }

    private fun Double.asSeconds(): Duration = toDuration(DurationUnit.SECONDS)

}
