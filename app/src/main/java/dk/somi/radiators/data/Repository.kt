package dk.somi.radiators.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import java.io.File

/** Something the user should read as is. */
class UserMessage(message: String) : Exception(message)

interface Scheduler {
    /** Replaces any earlier plan; null cancels it. */
    fun presetEndsAt(time: Long?)
    fun checkWindowsRegularly(enabled: Boolean)
}

/**
 * All state and every operation. Operations run one at a time, so the screen, the notification
 * listener and the background jobs can't get in each other's way.
 */
class Repository(
    private val file: File,
    private val api: TadoApi,
    private val scheduler: Scheduler,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(file.readJson<AppState>() ?: AppState())
    val state: StateFlow<AppState> = _state
    private val current get() = _state.value

    init {
        api.onQuota = { quota -> _state.update { it.copy(quota = quota) } }
    }

    // ---- Reading -------------------------------------------------------------------------------

    /** Two requests; more only when the room list is a day old or [reloadRooms] is set. */
    suspend fun refresh(reloadRooms: Boolean = false) = mutex.withLock {
        val home = ensureHome()
        if (reloadRooms || current.zones.isEmpty() || now() - current.zonesAt > DAY) {
            val zones = api.zones(home)
            change { it.copy(zones = zones, zonesAt = now()) }
        }
        loadRooms(home)
        val away = api.homeState(home).presence == "AWAY"
        change {
            // Home/away may have been switched in the tado app or on another phone.
            val active = when {
                it.unfinished != null -> it.active
                away && it.preset(it.active.id).kind != PresetKind.AWAY -> ActivePreset("away")
                !away && it.preset(it.active.id).kind == PresetKind.AWAY -> ActivePreset("normal")
                else -> it.active
            }
            it.copy(away = away, active = active)
        }
        endPresetIfDue()
    }

    private suspend fun ensureHome(): Long {
        current.homeId?.let { return it }
        val homes = api.me().homes
        change { AppState(homes = homes, quota = it.quota) }
        val first = homes.firstOrNull() ?: throw UserMessage("This tado account has no home")
        openHome(first.id)
        return first.id
    }

    private suspend fun openHome(id: Long) {
        if (api.home(id).generation == "LINE_X") {
            throw UserMessage("This home uses tado X, which this app doesn't support")
        }
        // Each home keeps its own state, because it holds the only copy of the original schedules.
        current.homeId?.let { savedHome(it).writeJson(current) }
        val saved = savedHome(id).readJson<AppState>() ?: AppState(homeId = id)
        change { saved.copy(homes = it.homes, quota = it.quota) }
        scheduler.presetEndsAt(current.active.until)
        scheduler.checkWindowsRegularly(current.windowReaction == WindowReaction.CHECK_REGULARLY)
    }

    private fun savedHome(id: Long) = File(file.parentFile, "home-$id.json")

    suspend fun switchHome(id: Long) {
        mutex.withLock { openHome(id) }
        refresh()
    }

    /** After logging in: keeps presets and settings if it's the same account. */
    suspend fun onLoggedIn() {
        mutex.withLock {
            val homes = api.me().homes
            if (homes.isEmpty()) throw UserMessage("This tado account has no home")
            change { it.copy(homes = homes) }
            if (homes.none { it.id == current.homeId }) openHome(homes.first().id)
        }
        refresh(reloadRooms = true)
    }

    private suspend fun loadRooms(home: Long) {
        val rooms = api.zoneStates(home)
        change { s ->
            s.copy(rooms = rooms, roomsAt = now(), windowOffUntil = s.windowOffUntil.filterValues { it > now() })
        }
    }

    // ---- Single rooms --------------------------------------------------------------------------

    suspend fun setRoom(zone: Int, target: Target) = mutex.withLock {
        val overlay = Overlay(Setting.of(target.celsius), current.changeLasts.termination())
        val saved = api.setOverlay(home(), zone, overlay)
        change { s ->
            val room = s.rooms[zone] ?: ZoneState()
            s.copy(
                rooms = s.rooms + (zone to room.copy(setting = saved.setting, overlay = saved)),
                windowOffUntil = s.windowOffUntil - zone,
            )
        }
    }

    suspend fun backToSchedule(zones: Collection<Int>) = mutex.withLock {
        api.clearOverlays(home(), zones)
        change { it.copy(windowOffUntil = it.windowOffUntil - zones.toSet()) }
        loadRooms(home())
    }

    suspend fun allOff() = mutex.withLock {
        val off = Overlay(Setting.of(null), Termination.untilUndone)
        api.setOverlays(home(), current.radiators.map { RoomOverlay(it.id, off) })
        log("All rooms turned off")
        loadRooms(home())
    }

    // ---- Presets -------------------------------------------------------------------------------

    suspend fun apply(presetId: String, until: Long? = null) = mutex.withLock { applyPreset(presetId, until) }

    private suspend fun applyPreset(presetId: String, until: Long?) {
        val preset = current.preset(presetId)
        val home = home()
        val rooms = current.radiators.map { it.id }
        if (rooms.isEmpty()) throw UserMessage("No radiators found in this home")
        change { it.copy(unfinished = ActivePreset(presetId, until)) }

        if (preset.kind == PresetKind.HOME) {
            prepareHomeDays(home)
            change { it.copy(onHomeSlots = true) }
        }
        api.setPresence(home, away = preset.kind == PresetKind.AWAY)
        val failed = when (preset.kind) {
            PresetKind.HOME -> switchSchedules(home) { it.home }
            // Without home days the app never moved any room away from its normal week.
            PresetKind.NORMAL -> if (current.homeDaysWritten.isEmpty()) emptyList() else switchSchedules(home) { it.normal }
            else -> emptyList()
        }
        val fixed = if (preset.kind == PresetKind.TEMPERATURES) preset.temps.filterKeys { it in rooms } else emptyMap()
        if (fixed.isNotEmpty()) {
            api.setOverlays(home, fixed.map { (zone, target) ->
                RoomOverlay(zone, Overlay(Setting.of(target.celsius), Termination.untilUndone))
            })
        }
        val following = rooms - fixed.keys
        if (following.isNotEmpty()) api.clearOverlays(home, following)
        if (failed.isNotEmpty()) throw UserMessage("${preset.name} didn't reach ${failed.joinToString()}")

        change {
            it.copy(
                active = ActivePreset(presetId, until),
                unfinished = null,
                away = preset.kind == PresetKind.AWAY,
                onHomeSlots = it.onHomeSlots && preset.kind != PresetKind.NORMAL,
                windowOffUntil = emptyMap(),
            )
        }
        log("Switched to ${preset.name}")
        scheduler.presetEndsAt(until)
        // The preset is in place; failing to read the new room states shouldn't look like a failure.
        try { loadRooms(home) } catch (_: java.io.IOException) {} catch (_: ApiException) {}
    }

    /** Switches every room even when some fail, and returns the names of those that did. */
    private suspend fun switchSchedules(home: Long, slot: (RoomSlots) -> Timetable): List<String> =
        current.radiators.filter { it.id in current.slots }.mapNotNull { zone ->
            try {
                api.setActiveTimetable(home, zone.id, slot(current.slots.getValue(zone.id)))
                null
            } catch (e: RateLimitException) {
                throw e
            } catch (_: ApiException) {
                zone.name
            }
        }

    suspend fun setPresetEnd(until: Long?) = mutex.withLock {
        change { it.copy(active = it.active.copy(until = until)) }
        scheduler.presetEndsAt(until)
    }

    /** Called when the app opens and by the background job at the end time. */
    suspend fun endPreset() = mutex.withLock { endPresetIfDue() }

    private suspend fun endPresetIfDue() {
        val until = current.active.until ?: return
        if (now() >= until) applyPreset("normal", null)
    }

    suspend fun savePreset(preset: Preset) = mutex.withLock {
        change { s ->
            val exists = s.customPresets.any { it.id == preset.id }
            s.copy(
                customPresets = if (exists) s.customPresets.map { if (it.id == preset.id) preset else it }
                else s.customPresets + preset
            )
        }
    }

    suspend fun deletePreset(id: String) = mutex.withLock {
        change { s -> s.copy(customPresets = s.customPresets.filter { it.id != id }) }
    }

    // ---- Schedules -----------------------------------------------------------------------------

    /** Reads each room's active schedule. Two requests per room, only for rooms not read before. */
    suspend fun loadSchedules() = mutex.withLock { ensureSchedules(home()) }

    private suspend fun ensureSchedules(home: Long) {
        for (zone in current.radiators.map { it.id }.filter { it !in current.slots }) {
            val active = api.activeTimetable(home, zone)
            val week = api.week(home, zone, active)
            change {
                it.copy(
                    slots = it.slots + (zone to RoomSlots(active, homeSlotFor(active))),
                    normalWeeks = it.normalWeeks + (zone to week),
                    originals = it.originals + (zone to OriginalSchedules(active, mapOf(active to week))),
                )
            }
        }
    }

    /** Picks up schedule changes made in the tado app. */
    suspend fun rereadSchedules() = mutex.withLock {
        val home = home()
        ensureSchedules(home)
        for (zone in current.radiators.map { it.id }) {
            val slots = current.slots.getValue(zone)
            val normal = api.week(home, zone, slots.normal)
            val homeDay = if (zone in current.homeDays) api.week(home, zone, slots.home).homeDay() else null
            change {
                it.copy(
                    normalWeeks = it.normalWeeks + (zone to normal),
                    homeDays = if (homeDay != null) it.homeDays + (zone to homeDay) else it.homeDays,
                )
            }
        }
    }

    /** Gives every room a home day, starting as a copy of its Saturday. */
    suspend fun setUpHomeDays() = mutex.withLock { prepareHomeDays(home()) }

    private suspend fun prepareHomeDays(home: Long) {
        ensureSchedules(home)
        for (zone in current.radiators.map { it.id }.filter { it !in current.homeDaysWritten }) {
            writeHomeDay(home, zone, current.homeDays[zone] ?: current.normalWeeks.getValue(zone).homeDay())
        }
    }

    private suspend fun writeHomeDay(home: Long, zone: Int, day: Day) {
        val slot = current.slots.getValue(zone).home
        backUp(home, zone, slot)
        change { it.copy(homeDays = it.homeDays + (zone to day.normalised()), homeDaysWritten = it.homeDaysWritten - zone) }
        slot.days.forEach { api.setDay(home, zone, slot, it, day) }
        change { it.copy(homeDaysWritten = it.homeDaysWritten + zone) }
    }

    /** Must run before the first write to a stored schedule that the app hasn't read yet. */
    private suspend fun backUp(home: Long, zone: Int, slot: Timetable) {
        val original = current.originals.getValue(zone)
        if (slot in original.weeks) return
        val week = api.week(home, zone, slot)
        change { it.copy(originals = it.originals + (zone to original.copy(weeks = original.weeks + (slot to week)))) }
    }

    suspend fun saveHomeDay(zones: Collection<Int>, day: Day) = mutex.withLock {
        zones.forEach { writeHomeDay(home(), it, day) }
    }

    /** Saves [day] for [zone] and copies it to the same weekdays in [alsoRooms] and to [alsoDays] in this room. */
    suspend fun saveNormalDay(
        zone: Int, dayType: String, day: Day,
        alsoRooms: Collection<Int> = emptyList(), alsoDays: Collection<String> = emptyList(),
    ) = mutex.withLock {
        val targets = (listOf(dayType) + alsoDays).distinct().map { zone to it } +
            alsoRooms.flatMap { room ->
                matchingDays(dayType, current.slots.getValue(room).normal).map { room to it }
            }
        for ((room, target) in targets) {
            api.setDay(home(), room, current.slots.getValue(room).normal, target, day)
            change { s ->
                val week = s.normalWeeks.getValue(room) + (target to day.normalised())
                s.copy(normalWeeks = s.normalWeeks + (room to week))
            }
        }
    }

    /** Changes which weekdays a room's normal week tells apart. */
    suspend fun changePattern(zone: Int, to: Timetable) = mutex.withLock {
        val home = home()
        val slots = current.slots.getValue(zone)
        if (slots.normal == to) return@withLock
        if (current.onHomeSlots) throw UserMessage("Switch to Normal first, then change this")
        val week = current.normalWeeks.getValue(zone).convertTo(slots.normal, to)
        backUp(home, zone, to)
        // If the home day sits in the slot we need, it moves to the one the normal week leaves behind.
        val homeMoves = slots.home == to
        if (homeMoves) change { it.copy(homeDaysWritten = it.homeDaysWritten - zone) }
        to.days.forEach { api.setDay(home, zone, to, it, week.getValue(it)) }
        api.setActiveTimetable(home, zone, to)
        change {
            it.copy(
                slots = it.slots + (zone to RoomSlots(to, if (homeMoves) slots.normal else slots.home)),
                normalWeeks = it.normalWeeks + (zone to week),
            )
        }
        if (homeMoves) current.homeDays[zone]?.let { writeHomeDay(home, zone, it) }
    }

    /** Puts back every schedule the app has overwritten and forgets its own home days. */
    suspend fun restoreOriginalSchedules() = mutex.withLock {
        val home = home()
        for ((zone, original) in current.originals) {
            for ((slot, week) in original.weeks) {
                for ((dayType, day) in week) api.setDay(home, zone, slot, dayType, day)
            }
            api.setActiveTimetable(home, zone, original.active)
        }
        change { s ->
            s.copy(
                slots = emptyMap(), normalWeeks = emptyMap(), homeDays = emptyMap(), originals = emptyMap(),
                homeDaysWritten = emptySet(), onHomeSlots = false,
                active = if (s.preset(s.active.id).kind == PresetKind.HOME) ActivePreset("normal") else s.active,
                unfinished = null,
            )
        }
        log("Original schedules restored")
        loadRooms(home)
    }

    // ---- Away temperatures ---------------------------------------------------------------------

    suspend fun loadAwayTemperatures() = mutex.withLock {
        for (zone in current.radiators.map { it.id }.filter { it !in current.awayConfigs }) {
            val config = api.awayConfiguration(home(), zone)
            change { it.copy(awayConfigs = it.awayConfigs + (zone to config)) }
        }
    }

    suspend fun setAwayTemperature(zone: Int, target: Target) = mutex.withLock {
        // Sent back as received apart from the temperature, so unknown fields survive.
        val config = JsonObject(
            current.awayConfigs.getValue(zone) +
                ("setting" to AppJson.encodeToJsonElement(Setting.of(target.celsius))) +
                ("autoAdjust" to JsonPrimitive(false))
        )
        api.setAwayConfiguration(home(), zone, config)
        change { it.copy(awayConfigs = it.awayConfigs + (zone to config)) }
    }

    // ---- Open window ---------------------------------------------------------------------------

    suspend fun setWindowDetection(zone: Int, enabled: Boolean, minutes: Int) = mutex.withLock {
        api.setWindowDetection(home(), zone, enabled, minutes * 60)
        change { s ->
            s.copy(zones = s.zones.map {
                if (it.id == zone) it.copy(openWindowDetection = OpenWindowDetection(true, enabled, minutes * 60)) else it
            })
        }
    }

    suspend fun setWindowReaction(reaction: WindowReaction) = mutex.withLock {
        change { it.copy(windowReaction = reaction) }
        scheduler.checkWindowsRegularly(reaction == WindowReaction.CHECK_REGULARLY)
    }

    /** The window button on a room: heating off for the room's window time, or back on. */
    suspend fun toggleWindow(zone: Int) = mutex.withLock {
        val home = home()
        val room = current.rooms[zone]
        when {
            room?.openWindow != null -> api.cancelOpenWindow(home, zone)
            zone in current.windowOffUntil -> api.clearOverlays(home, listOf(zone))
            else -> {
                pauseForWindow(home, zone, detected = room?.openWindowDetected == true)
                return@withLock
            }
        }
        change { it.copy(windowOffUntil = it.windowOffUntil - zone) }
        loadRooms(home)
    }

    /**
     * Turns the heating off in rooms where tado reports an open window.
     * [hint] is the text of the tado notification that led here. Returns the rooms it paused.
     */
    suspend fun reactToOpenWindows(hint: String? = null): List<String> = mutex.withLock {
        val home = home()
        loadRooms(home)
        fun waiting() = current.radiators.filter { zone ->
            val room = current.rooms[zone.id]
            room != null && room.openWindowDetected && room.openWindow == null && room.setting?.power != "OFF"
        }
        if (waiting().isEmpty() && hint != null) {
            // In case the overview leaves the flag out: ask for the rooms the notification names.
            for (zone in current.radiators.filter { hint.contains(it.name, ignoreCase = true) }) {
                val room = api.zoneState(home, zone.id)
                change { it.copy(rooms = it.rooms + (zone.id to room)) }
            }
        }
        waiting().map { zone ->
            pauseForWindow(home, zone.id, detected = true)
            zone.name
        }
    }

    /**
     * Uses tado's own open-window mode where that works. Where it is refused or ignored
     * (nothing detected, or no subscription), the room is turned off on a timer instead.
     */
    private suspend fun pauseForWindow(home: Long, zone: Int, detected: Boolean) {
        val info = current.radiators.first { it.id == zone }
        val seconds = info.openWindowDetection?.timeoutInSeconds?.takeIf { it >= 300 } ?: 900
        if (detected) {
            try {
                api.activateOpenWindow(home, zone)
                val room = api.zoneState(home, zone)
                change { it.copy(rooms = it.rooms + (zone to room)) }
                if (room.openWindow != null) {
                    log("${info.name}: window open, tado paused the heating")
                    return
                }
            } catch (e: RateLimitException) {
                throw e
            } catch (_: ApiException) {
                // Refused; fall through to the timer.
            }
        }
        val saved = api.setOverlay(home, zone, Overlay(Setting.of(null), Termination.timer(seconds)))
        change { s ->
            val room = s.rooms[zone] ?: ZoneState()
            s.copy(
                rooms = s.rooms + (zone to room.copy(setting = saved.setting, overlay = saved)),
                windowOffUntil = s.windowOffUntil + (zone to now() + seconds * 1000L),
            )
        }
        log("${info.name}: window open, heating off for ${seconds / 60} min")
    }

    // ---- Settings and bookkeeping --------------------------------------------------------------

    suspend fun setChangeLasts(value: ChangeLasts) = mutex.withLock { change { it.copy(changeLasts = value) } }

    fun log(text: String) = change { it.copy(log = (listOf(LogEntry(now(), text)) + it.log).take(50)) }

    private fun home() = current.homeId ?: throw UserMessage("Not connected to a home yet")

    @Synchronized
    private fun change(edit: (AppState) -> AppState) {
        _state.update(edit)
        file.writeAtomically(AppJson.encodeToString(_state.value))
    }
}

private const val DAY = 24 * 3600 * 1000L
