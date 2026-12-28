package dk.somi.radiators

import dk.somi.radiators.data.AppJson
import dk.somi.radiators.data.Block
import dk.somi.radiators.data.Step
import dk.somi.radiators.data.Timetable
import dk.somi.radiators.data.convertTo
import dk.somi.radiators.data.homeDay
import dk.somi.radiators.data.homeSlotFor
import dk.somi.radiators.data.matchingDays
import dk.somi.radiators.data.normalised
import dk.somi.radiators.data.parseQuota
import dk.somi.radiators.data.toBlocks
import dk.somi.radiators.data.toWeek
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek

class ScheduleTest {
    private val weekday = listOf(Step(0, 17.0), Step(420, 21.0), Step(1350, null))
    private val saturday = listOf(Step(0, 17.0), Step(540, 21.5))
    private val sunday = listOf(Step(0, 16.0))
    private val week = mapOf("MONDAY_TO_FRIDAY" to weekday, "SATURDAY" to saturday, "SUNDAY" to sunday)

    @Test fun `blocks cover the day from midnight to midnight`() {
        val blocks = weekday.toBlocks("MONDAY_TO_FRIDAY")
        assertEquals(listOf("00:00", "07:00", "22:30"), blocks.map { it.start })
        assertEquals(listOf("07:00", "22:30", "00:00"), blocks.map { it.end })
        assertEquals(listOf("ON", "ON", "OFF"), blocks.map { it.setting.power })
    }

    @Test fun `a week survives the trip through tado's format`() {
        val json = AppJson.encodeToString(week.flatMap { (type, day) -> day.toBlocks(type) })
        assertFalse(json.contains("null"))
        assertEquals(week, AppJson.decodeFromString<List<Block>>(json).toWeek())
    }

    @Test fun `tado's flag for heating while away is kept`() {
        val day = listOf(Step(0, 17.0, evenWhenAway = true))
        assertEquals(mapOf("SUNDAY" to day), day.toBlocks("SUNDAY").toWeek())
    }

    @Test fun `a home day is a saturday`() {
        assertEquals(saturday, week.homeDay())
        assertEquals(sunday, mapOf("MONDAY_TO_SUNDAY" to sunday).homeDay())
    }

    @Test fun `changing the pattern keeps each weekday`() {
        val seven = week.convertTo(Timetable.THREE_DAY, Timetable.SEVEN_DAY)
        assertEquals(7, seven.size)
        assertEquals(weekday, seven["FRIDAY"])
        assertEquals(saturday, seven["SATURDAY"])
        assertEquals(sunday, seven["SUNDAY"])
        assertEquals(week, seven.convertTo(Timetable.SEVEN_DAY, Timetable.THREE_DAY))
        assertEquals(mapOf("MONDAY_TO_SUNDAY" to weekday), week.convertTo(Timetable.THREE_DAY, Timetable.ONE_DAY))
    }

    @Test fun `copying between rooms finds the same weekdays`() {
        assertEquals(listOf("MONDAY_TO_FRIDAY"), matchingDays("TUESDAY", Timetable.THREE_DAY))
        assertEquals(listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"), matchingDays("MONDAY_TO_FRIDAY", Timetable.SEVEN_DAY))
        assertEquals(listOf("MONDAY_TO_SUNDAY"), matchingDays("SUNDAY", Timetable.ONE_DAY))
    }

    @Test fun `every weekday has a plan in every pattern`() {
        Timetable.entries.forEach { t -> DayOfWeek.entries.forEach { t.dayTypeFor(it) } }
    }

    @Test fun `the home day never takes the slot of the normal week`() =
        Timetable.entries.forEach { assertNotEquals(it, homeSlotFor(it)) }

    @Test fun `days are sorted, unique and start at midnight`() {
        assertEquals(
            listOf(Step(0, 18.0), Step(600, 21.0)),
            listOf(Step(600, 20.0), Step(30, 18.0), Step(600, 21.0)).normalised(),
        )
    }

    @Test fun `the daily quota is read from the headers`() {
        val used = parseQuota("\"perday\";r=0;t=123", "\"perday\";q=1000;w=86400", 1_000)!!
        assertEquals(1000, used.limit)
        assertEquals(0, used.remaining)
        assertEquals(124_000L, used.resetAt)
        assertNull(parseQuota("\"perday\";r=55", null, 0)!!.resetAt)
        assertNull(parseQuota(null, null, 0))
    }
}
