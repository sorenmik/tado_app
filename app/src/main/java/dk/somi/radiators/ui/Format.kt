package dk.somi.radiators.ui

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private val time = DateTimeFormatter.ofPattern("HH:mm")
private val dayAndDate = DateTimeFormatter.ofPattern("EEE d MMM")

private fun local(millis: Long): ZonedDateTime = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())

fun timeText(millis: Long): String = local(millis).format(time)

/** "14:30", "tomorrow 06:00" or "Fri 2 Jan 06:00". */
fun whenText(millis: Long): String {
    val at = local(millis)
    val today = LocalDate.now()
    return when (at.toLocalDate()) {
        today -> at.format(time)
        today.plusDays(1) -> "tomorrow ${at.format(time)}"
        else -> "${at.format(dayAndDate)} ${at.format(time)}"
    }
}

/** An end at midnight reads better as "the end of" the day before. */
fun endText(millis: Long): String {
    val at = local(millis)
    if (at.toLocalTime() != LocalTime.MIDNIGHT) return whenText(millis)
    val lastDay = at.toLocalDate().minusDays(1)
    return when (lastDay) {
        LocalDate.now() -> "the end of today"
        LocalDate.now().plusDays(1) -> "the end of tomorrow"
        else -> "the end of ${lastDay.format(dayAndDate)}"
    }
}

/** Midnight after [date], in this phone's time zone. */
fun endOf(date: LocalDate): Long = date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** tado writes times both as 2024-08-14T23:07:13Z and with milliseconds. */
fun parseTime(text: String?): Long? = text?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
