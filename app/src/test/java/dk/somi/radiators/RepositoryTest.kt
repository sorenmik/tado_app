package dk.somi.radiators

import dk.somi.radiators.data.Preset
import dk.somi.radiators.data.PresetKind
import dk.somi.radiators.data.Step
import dk.somi.radiators.data.Target
import dk.somi.radiators.data.Timetable
import dk.somi.radiators.data.UserMessage
import dk.somi.radiators.data.WindowReaction
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val tado = FakeTado()
    private lateinit var phone: Phone
    private val repo get() = phone.repo
    private val living get() = tado.rooms.getValue(1)
    private val bath get() = tado.rooms.getValue(2)

    @Before fun setUp() { phone = Phone(folder.root, tado); runBlocking { repo.refresh() }; tado.calls.clear() }
    @After fun tearDown() = tado.server.shutdown()

    @Test fun `opening the app only reads and costs two requests`() = runBlocking {
        repo.refresh()
        assertEquals(listOf("GET /homes/9/zoneStates", "GET /homes/9/state"), tado.calls)
        assertEquals(listOf("Living room", "Bathroom"), phone.state.radiators.map { it.name })
    }

    @Test fun `tado X homes are refused`() {
        tado.generation = "LINE_X"
        val other = Phone(folder.newFolder(), tado)
        assertThrows(UserMessage::class.java) { runBlocking { other.repo.refresh() } }
    }

    @Test fun `the home day runs saturday's schedule without touching the normal week`() = runBlocking {
        living.overlay = "{}"
        repo.apply("home")
        assertEquals(Timetable.ONE_DAY, living.active)
        assertEquals(FakeTado.SATURDAY, living.weeks[Timetable.ONE_DAY]!!["MONDAY_TO_SUNDAY"])
        assertEquals(FakeTado.WEEKDAY, living.weeks[Timetable.THREE_DAY]!!["MONDAY_TO_FRIDAY"])
        // This room's normal week already uses the "every day" slot, so its home day goes elsewhere.
        assertEquals(Timetable.THREE_DAY, bath.active)
        assertEquals(FakeTado.BATHROOM, bath.weeks[Timetable.ONE_DAY]!!["MONDAY_TO_SUNDAY"])
        assertNull(living.overlay)

        repo.apply("normal")
        assertEquals(Timetable.THREE_DAY, living.active)
        assertEquals(Timetable.ONE_DAY, bath.active)
    }

    @Test fun `putting the original schedules back restores everything`() = runBlocking {
        val before = tado.snapshot()
        repo.apply("home")
        repo.saveHomeDay(listOf(1, 2), listOf(Step(0, 22.0)))
        repo.apply("normal")
        repo.saveNormalDay(1, "SUNDAY", listOf(Step(0, 24.0)), alsoRooms = listOf(2), alsoDays = listOf("SATURDAY"))
        repo.changePattern(1, Timetable.SEVEN_DAY)
        repo.changePattern(2, Timetable.THREE_DAY)
        phone.restart()
        repo.restoreOriginalSchedules()
        assertEquals(before, tado.snapshot())
        assertTrue(phone.state.homeDays.isEmpty())
    }

    @Test fun `an interrupted preset is reported and can be finished`() = runBlocking {
        tado.failOnce = Regex("PUT .*/zones/2/schedule/activeTimetable") to 500
        assertThrows(UserMessage::class.java) { runBlocking { repo.apply("home", until = 5) } }
        assertEquals("home", phone.state.unfinished?.id)
        assertEquals("normal", phone.state.active.id)
        phone.restart()
        repo.apply(phone.state.unfinished!!.id)
        assertNull(phone.state.unfinished)
        assertEquals(Timetable.THREE_DAY, bath.active)
    }

    @Test fun `a home day that only half arrived is written again`() = runBlocking {
        tado.failOnce = Regex("PUT .*/zones/2/schedule/timetables/1/blocks/SATURDAY") to 500
        assertThrows(Exception::class.java) { runBlocking { repo.setUpHomeDays() } }
        assertEquals(listOf(Step(0, 6.0)), bath.weeks[Timetable.THREE_DAY]!!["SATURDAY"])
        repo.apply("home")
        assertEquals(setOf(FakeTado.BATHROOM), bath.weeks[Timetable.THREE_DAY]!!.values.toSet())
    }

    @Test fun `a preset with an end goes back to the normal week, also after a restart`() = runBlocking {
        repo.apply("home")
        repo.setPresetEnd(phone.time + 1000)
        assertEquals(phone.time + 1000, phone.scheduler.endsAt)
        repo.endPreset()
        assertEquals("home", phone.state.active.id)
        phone.restart()
        phone.time += 1000
        repo.endPreset()
        assertEquals("normal", phone.state.active.id)
        assertEquals(Timetable.THREE_DAY, living.active)
        assertNull(phone.scheduler.endsAt)
    }

    @Test fun `away takes two writes, and coming home elsewhere is noticed`() = runBlocking {
        repo.apply("away")
        assertEquals(listOf("PUT /homes/9/presenceLock", "DELETE /homes/9/overlay?rooms=1,2"), tado.writes)
        assertTrue(phone.state.away)
        tado.presence = "HOME"
        repo.refresh()
        assertEquals("normal", phone.state.active.id)
    }

    @Test fun `a custom preset sets its rooms in one request and leaves the others on schedule`() = runBlocking {
        bath.overlay = "{}"
        repo.savePreset(Preset("p", "Party", PresetKind.TEMPERATURES, mapOf(1 to Target(23.0))))
        repo.apply("p")
        assertEquals(1, tado.writes.count { it.startsWith("POST") })
        assertTrue(living.overlay!!.contains("23.0") && living.overlay!!.contains("MANUAL"))
        assertNull(bath.overlay)
    }

    @Test fun `a room set to off and back keeps the slider in step`() = runBlocking {
        repo.setRoom(1, Target(null))
        assertTrue(living.overlay!!.contains("OFF"))
        assertNull(phone.state.rooms.getValue(1).setting!!.celsius)
        repo.backToSchedule(listOf(1))
        assertNull(phone.state.rooms.getValue(1).overlay)
    }

    @Test fun `changing the pattern keeps both the week and the home day`() = runBlocking {
        repo.setUpHomeDays()
        val homeDay = listOf(Step(0, 18.5), Step(600, 22.5))
        repo.saveHomeDay(listOf(1), homeDay)
        repo.changePattern(1, Timetable.ONE_DAY) // The slot the home day was in.
        assertEquals(Timetable.ONE_DAY, living.active)
        assertEquals(FakeTado.WEEKDAY, living.weeks[Timetable.ONE_DAY]!!["MONDAY_TO_SUNDAY"])
        repo.apply("home")
        assertEquals(Timetable.THREE_DAY, living.active)
        assertEquals(setOf(homeDay), living.weeks[Timetable.THREE_DAY]!!.values.toSet())
        assertThrows(UserMessage::class.java) { runBlocking { repo.changePattern(1, Timetable.SEVEN_DAY) } }
        Unit
    }

    // ---- Open window ----

    @Test fun `a detected window switches tado's own open window mode on`() = runBlocking {
        living.windowDetected = true
        assertEquals(listOf("Living room"), repo.reactToOpenWindows("Open window in Living room"))
        assertTrue(living.windowMode)
        assertNull(living.overlay)
        assertNotNull(phone.state.rooms.getValue(1).openWindow)
        assertEquals(emptyList<String>(), repo.reactToOpenWindows("Open window in Living room"))
    }

    @Test fun `when tado ignores the request the room goes off on a timer`() = runBlocking {
        living.windowDetected = true
        tado.activateWorks = false
        repo.reactToOpenWindows()
        assertTrue(living.overlay!!.contains("OFF") && living.overlay!!.contains("\"durationInSeconds\":900"))
        tado.calls.clear()
        repo.reactToOpenWindows() // Must not extend the pause.
        assertEquals(emptyList<String>(), tado.writes)
        repo.toggleWindow(1)
        assertNull(living.overlay)
    }

    @Test fun `when tado refuses the request the room goes off on a timer`() = runBlocking {
        living.windowDetected = true
        tado.failOnce = Regex("openWindow/activate") to 403
        repo.reactToOpenWindows()
        assertTrue(living.overlay!!.contains("OFF"))
    }

    @Test fun `the room is found by name when the overview leaves the flag out`() = runBlocking {
        tado.flagInOverview = false
        living.windowDetected = true
        assertEquals(listOf("Living room"), repo.reactToOpenWindows("Fenster offen: living room"))
        assertTrue(living.windowMode)
    }

    @Test fun `other tado notifications change nothing`() = runBlocking {
        assertEquals(emptyList<String>(), repo.reactToOpenWindows("Bathroom: low battery"))
        assertEquals(emptyList<String>(), tado.writes)
    }

    @Test fun `the window button works without tado having noticed`() = runBlocking {
        repo.toggleWindow(2)
        assertTrue(bath.overlay!!.contains("OFF"))
        assertEquals(phone.time + 900_000, phone.state.windowOffUntil[2])
        repo.setWindowReaction(WindowReaction.CHECK_REGULARLY)
        assertTrue(phone.scheduler.polling)
    }
}
