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

/** The whole number of [unit]s in this duration, rounded down. */
public fun Duration.inWhole(unit: CalendarUnit): Long =
    Math.floorDiv(inWholeMilliseconds, unit.milliseconds)

/**
 * A human-readable duration: `10.minutes.readable()` → `"10 minutes"`,
 * `20.weeks.readable()` → `"4 months"`, `5.minutes.readable(abbreviated = true)` →
 * `"5min"`.
 *
 * Without [unit], the largest unit that fits is chosen: seconds under a minute, minutes
 * under an hour, hours under a day, days under a week, weeks under a month (30 days),
 * months under a year (365 days), then years. The count is rounded down.
 */
public fun Duration.readable(unit: CalendarUnit? = null, abbreviated: Boolean = false): String {
    val chosen = unit ?: CalendarUnit.entries.last { it == CalendarUnit.SECOND || this >= it.asDuration() }
    val count = inWhole(chosen)
    return when {
        abbreviated -> "$count${chosen.abbreviation}"
        count == 1L -> "$count ${chosen.singular}"
        else -> "$count ${chosen.singular}s"
    }
}

/**
 * A clock-style duration: `"HH:MM"` (or `"HH:MM:SS"` when [includingSeconds]) when it
 * has whole hours, otherwise `"MM:SS"`. Fractions of a second are dropped.
 */
public fun Duration.digitalDuration(includingSeconds: Boolean = false): String {
    val total = inWholeSeconds
    val hours = total / 3_600
    val minutes = (total % 3_600) / 60
    val seconds = total % 60
    return when {
        hours > 0 && includingSeconds -> "${hours.twoDigits()}:${minutes.twoDigits()}:${seconds.twoDigits()}"
        hours > 0 -> "${hours.twoDigits()}:${minutes.twoDigits()}"
        else -> "${minutes.twoDigits()}:${seconds.twoDigits()}"
    }
}

private fun CalendarUnit.asDuration(): Duration =
    milliseconds.toDuration(DurationUnit.MILLISECONDS)
