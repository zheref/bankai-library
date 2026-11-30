package io.zheref.bankai.core.parity

import kotlinx.datetime.*
import kotlin.time.Clock
import kotlin.time.Instant
import java.time.Month
import java.time.Year
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

public fun Instant.asLocalTime(timeZone: TimeZone = TimeZone.currentSystemDefault()): LocalTime {
    return this.toLocalDateTime(timeZone).time
}

public fun Instant.Companion.fromDateComponents(
    year: Int,
    month: Month,
    day: Int,
    timeZone: TimeZone = TimeZone.currentSystemDefault()
): Instant =
    LocalDateTime(year, month, day, 0, 0, 0)
        .toInstant(timeZone)

public fun Instant.Companion.fromTimeComponents(
    hour: Int,
    min: Int,
    sec: Int = 0,
    timeZone: TimeZone = TimeZone.currentSystemDefault()
): Instant =
    Clock.System.todayIn(timeZone)
        .atTime(hour, min, sec)
        .toInstant(timeZone)

public val Instant.aDayOut get(): Instant = this.plus(1.days)

public fun Instant.endOfDay(
    timeZone: TimeZone = TimeZone.currentSystemDefault()
): Instant =
    toLocalDateTime(timeZone)
        .date
        .atTime(23, 59, 59)
        .toInstant(TimeZone.currentSystemDefault())

/** This instant plus 24 hours. The same as [aDayOut], under the Swift and TypeScript name. */
public val Instant.oneDayOut: Instant get() = this.plus(1.days)

/**
 * Today in [timeZone], as read from [clock], at [hours]:[minutes]:[seconds] wall-clock
 * time.
 */
public fun Instant.Companion.todayAt(
    hours: Int,
    minutes: Int,
    seconds: Int = 0,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
    clock: Clock = Clock.System,
): Instant =
    clock.todayIn(timeZone)
        .atTime(hours, minutes, seconds)
        .toInstant(timeZone)

/** The start (usually midnight) of this instant's day in [timeZone]. */
public fun Instant.startOfDay(
    timeZone: TimeZone = TimeZone.currentSystemDefault()
): Instant =
    toLocalDateTime(timeZone)
        .date
        .atStartOfDayIn(timeZone)

/** 09:00 on this instant's day in [timeZone]. */
public fun Instant.businessStartOfDay(
    timeZone: TimeZone = TimeZone.currentSystemDefault()
): Instant =
    toLocalDateTime(timeZone)
        .date
        .atTime(9, 0, 0)
        .toInstant(timeZone)

/** Hours past the start of the day in [timeZone], minutes as a fraction: 13:30 → `13.5`. */
public fun Instant.hoursUponDay(
    timeZone: TimeZone = TimeZone.currentSystemDefault()
): Double {
    val time = toLocalDateTime(timeZone).time
    return time.hour + time.minute / 60.0
}

/** Whole minutes past the start of the day in [timeZone]: 13:30 → `810`. */
public fun Instant.minutesUponDay(
    timeZone: TimeZone = TimeZone.currentSystemDefault()
): Int {
    val time = toLocalDateTime(timeZone).time
    return time.hour * 60 + time.minute
}

/** The wall-clock time in [timeZone] as `"HH:mm"`, or `"HH:mm:ss"` when [includingSeconds]. */
public fun Instant.digitalTime(
    includingSeconds: Boolean = false,
    timeZone: TimeZone = TimeZone.currentSystemDefault()
): String {
    val time = toLocalDateTime(timeZone).time
    val hoursAndMinutes = "${time.hour.twoDigits()}:${time.minute.twoDigits()}"
    return if (includingSeconds) "$hoursAndMinutes:${time.second.twoDigits()}" else hoursAndMinutes
}

/**
 * Whether this instant is less than [duration] before [clock]'s now. An instant in the
 * future always is.
 */
public fun Instant.isWithinLast(duration: Duration, clock: Clock = Clock.System): Boolean =
    clock.now() - this < duration

/**
 * Whether this instant is less than [duration] after [clock]'s now. An instant in the
 * past always is.
 */
public fun Instant.isWithinNext(duration: Duration, clock: Clock = Clock.System): Boolean =
    this - clock.now() < duration

internal fun Number.twoDigits(): String = toString().padStart(2, '0')
