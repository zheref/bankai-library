package io.zheref.bankai.core.utils

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.toDuration

public val Int.minutes: Duration get() {
    return this.toDuration(DurationUnit.MINUTES)
}

public val Int.seconds: Duration get() {
    return this.toDuration(DurationUnit.SECONDS)
}

/** [this] weeks of 7 days. */
public val Int.weeks: Duration get() {
    return (this * 7).toDuration(DurationUnit.DAYS)
}

/** [this] months of 30 days, as in the Swift and TypeScript packages. */
public val Int.months: Duration get() {
    return (this * 30).toDuration(DurationUnit.DAYS)
}

/** [this] years of 365 days, as in the Swift and TypeScript packages. */
public val Int.years: Duration get() {
    return (this * 365).toDuration(DurationUnit.DAYS)
}

public fun Instant.toLocalDate(timezone: TimeZone = TimeZone.currentSystemDefault()): LocalDate {
    return toLocalDateTime(timezone).date
}

public fun Instant.toLocalTime(timezone: TimeZone = TimeZone.currentSystemDefault()): LocalTime {
    return toLocalDateTime(timezone).time
}