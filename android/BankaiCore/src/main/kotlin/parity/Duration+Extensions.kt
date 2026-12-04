package io.zheref.bankai.core.parity

import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.toDuration

/**
 * Calendar-sized units for reading a [Duration]. A month is 30 days and a year is 365
 * days, as in the Swift and TypeScript packages.
 */
public enum class CalendarUnit(
    internal val singular: String,
    internal val abbreviation: String,
    internal val milliseconds: Long,
) {
    SECOND("second", "sec", 1_000L),
    MINUTE("minute", "min", 60 * SECOND.milliseconds),
    HOUR("hour", "h", 60 * MINUTE.milliseconds),
    DAY("day", "d", 24 * HOUR.milliseconds),
    WEEK("week", "wk.", 7 * DAY.milliseconds),
    MONTH("month", "mo.", 30 * DAY.milliseconds),
    YEAR("year", "yr.", 365 * DAY.milliseconds),
}

/**
 * The whole number of [unit]s in this duration, rounded down (toward negative infinity),
 * exactly, at the duration's full precision: `(-1).nanoseconds.inWhole(CalendarUnit.SECOND)`
 * is `-1`, and one nanosecond below minus one second is `-2`. This is the TypeScript
 * package's `convert()`, which floors.
 *
 * An infinite duration is [Long.MAX_VALUE] or [Long.MIN_VALUE] by its sign, as the standard
 * `inWhole…` properties saturate. [readable] reads the absolute value, so its count rounds
 * toward zero instead.
 */
public fun Duration.inWhole(unit: CalendarUnit): Long {
    if (isInfinite()) return if (isPositive()) Long.MAX_VALUE else Long.MIN_VALUE
    // Every unit is a whole number of seconds. The whole seconds, truncated toward zero, fit
    // in a Long for every finite duration; what truncation dropped is under one second and
    // carries the duration's sign, so it only matters when it is negative and the truncated
    // seconds sit exactly on a unit boundary.
    val unitSeconds = unit.milliseconds / 1_000
    val wholeSeconds = inWholeSeconds
    val units = Math.floorDiv(wholeSeconds, unitSeconds)
    val belowWholeSeconds = this < wholeSeconds.toDuration(DurationUnit.SECONDS)
    return if (belowWholeSeconds && Math.floorMod(wholeSeconds, unitSeconds) == 0L) units - 1 else units
}

/**
 * A human-readable duration: `10.minutes.readable()` → `"10 minutes"`,
 * `20.weeks.readable()` → `"4 months"`, `5.minutes.readable(abbreviated = true)` →
 * `"5min"`.
 *
 * Without [unit], the largest unit that fits is chosen: seconds under a minute, minutes
 * under an hour, hours under a day, days under a week, weeks under a month (30 days),
 * months under a year (365 days), then years. The count is rounded down.
 *
 * A negative duration reads as `"-"` before the reading of its absolute value, so the
 * unit and count are chosen exactly as for the positive duration and the count is
 * rounded toward zero: `(-65).seconds.readable()` → `"-1 minute"`,
 * `(-90).seconds.readable(CalendarUnit.MINUTE)` → `"-1 minute"`. A duration whose count
 * rounds to 0 carries no sign: half a second either way reads `"0 seconds"`. This is the
 * TypeScript package's behaviour.
 */
public fun Duration.readable(unit: CalendarUnit? = null, abbreviated: Boolean = false): String {
    val magnitude = absoluteValue
    val chosen = unit ?: CalendarUnit.entries.last { it == CalendarUnit.SECOND || magnitude >= it.asDuration() }
    val count = magnitude.inWhole(chosen)
    val sign = if (isNegative() && count > 0) "-" else ""
    return when {
        abbreviated -> "$sign$count${chosen.abbreviation}"
        count == 1L -> "$sign$count ${chosen.singular}"
        else -> "$sign$count ${chosen.singular}s"
    }
}

/**
 * A clock-style duration: `"HH:MM"` (or `"HH:MM:SS"` when [includingSeconds]) when it
 * has whole hours, otherwise `"MM:SS"`. Fractions of a second are dropped.
 *
 * A negative duration is `"-"` before the clock of its absolute value:
 * `(-65).seconds.digitalDuration()` → `"-01:05"`. A duration under one second in
 * magnitude carries no sign: it reads `"00:00"`. This is the TypeScript package's
 * behaviour.
 */
public fun Duration.digitalDuration(includingSeconds: Boolean = false): String {
    val total = absoluteValue.inWholeSeconds
    val sign = if (isNegative() && total > 0) "-" else ""
    val hours = total / 3_600
    val minutes = (total % 3_600) / 60
    val seconds = total % 60
    return when {
        hours > 0 && includingSeconds -> "$sign${hours.twoDigits()}:${minutes.twoDigits()}:${seconds.twoDigits()}"
        hours > 0 -> "$sign${hours.twoDigits()}:${minutes.twoDigits()}"
        else -> "$sign${minutes.twoDigits()}:${seconds.twoDigits()}"
    }
}

private fun CalendarUnit.asDuration(): Duration =
    milliseconds.toDuration(DurationUnit.MILLISECONDS)
