package dk.somi.radiators.data

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.util.Locale

/** The three schedules tado stores side by side for every room. One of them is active at a time. */
enum class Timetable(val id: Int, val label: String, val days: List<String>) {
    ONE_DAY(0, "Same every day", listOf("MONDAY_TO_SUNDAY")),
    THREE_DAY(1, "Weekdays, Sat, Sun", listOf("MONDAY_TO_FRIDAY", "SATURDAY", "SUNDAY")),
    SEVEN_DAY(2, "Each day", DayOfWeek.entries.map { it.name });

    /** The day type that holds the plan for [day]. */
    fun dayTypeFor(day: DayOfWeek): String = days.first { day in weekdaysOf(it) }

    companion object {
        fun byId(id: Int) = entries.first { it.id == id }
    }
}

fun weekdaysOf(dayType: String): Set<DayOfWeek> = when (dayType) {
    "MONDAY_TO_SUNDAY" -> DayOfWeek.entries.toSet()
    "MONDAY_TO_FRIDAY" -> DayOfWeek.entries.filter { it <= DayOfWeek.FRIDAY }.toSet()
    else -> setOf(DayOfWeek.valueOf(dayType))
}

fun dayTypeLabel(dayType: String) = when (dayType) {
    "MONDAY_TO_SUNDAY" -> "every day"
    "MONDAY_TO_FRIDAY" -> "Monday to Friday"
    else -> dayType.lowercase().replaceFirstChar { it.uppercase() }
}

/** From [minute] past midnight until the next step the room is kept at [celsius]; null means off. */
@Serializable data class Step(val minute: Int, val celsius: Double?, val evenWhenAway: Boolean = false)

typealias Day = List<Step>
/** Plans by tado day type. */
typealias Week = Map<String, Day>

const val DAY_MINUTES = 24 * 60

fun clock(minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", (minute / 60) % 24, minute % 60)

private fun parseClock(text: String): Int = text.split(":").let { it[0].toInt() * 60 + it[1].toInt() }

/** Sorted, no two steps at the same time, and always starting at midnight. */
fun Day.normalised(): Day {
    val sorted = sortedBy { it.minute }.associateBy { it.minute }.values.toList()
    if (sorted.isEmpty()) return listOf(Step(0, 18.0))
    return if (sorted[0].minute == 0) sorted else listOf(sorted[0].copy(minute = 0)) + sorted.drop(1)
}

fun List<Block>.toWeek(): Week = groupBy { it.dayType }.mapValues { (_, blocks) ->
    blocks.map { Step(parseClock(it.start), it.setting.celsius, it.geolocationOverride) }.normalised()
}

fun Day.toBlocks(dayType: String): List<Block> = normalised().let { steps ->
    steps.mapIndexed { i, step ->
        Block(
            dayType = dayType,
            start = clock(step.minute),
            end = clock(steps.getOrNull(i + 1)?.minute ?: 0),
            geolocationOverride = step.evenWhenAway,
            setting = Setting.of(step.celsius),
        )
    }
}

/** A day at home looks like a Saturday, unless the room has no separate Saturday. */
fun Week.homeDay(): Day =
    this["SATURDAY"] ?: this["MONDAY_TO_SUNDAY"] ?: values.firstOrNull() ?: listOf(Step(0, 18.0))

/** Rewrites a week for another day pattern, keeping each weekday's plan where the pattern allows it. */
fun Week.convertTo(from: Timetable, to: Timetable): Week = to.days.associateWith { target ->
    getValue(from.dayTypeFor(weekdaysOf(target).min()))
}

/** Day types in [target] that cover the same weekdays as [dayType]; used when copying between rooms. */
fun matchingDays(dayType: String, target: Timetable): List<String> =
    target.days.filter { day -> weekdaysOf(day).any { it in weekdaysOf(dayType) } }

/** The schedule slot to use for home days: any one that the normal week doesn't use. */
fun homeSlotFor(normal: Timetable): Timetable =
    if (normal == Timetable.ONE_DAY) Timetable.THREE_DAY else Timetable.ONE_DAY
