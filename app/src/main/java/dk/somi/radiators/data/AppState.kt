package dk.somi.radiators.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** A target temperature; null means off. */
@Serializable data class Target(val celsius: Double?)

enum class PresetKind { NORMAL, HOME, AWAY, TEMPERATURES }

/** [temps] is only used by TEMPERATURES; rooms that aren't in it keep following their schedule. */
@Serializable data class Preset(
    val id: String,
    val name: String,
    val kind: PresetKind,
    val temps: Map<Int, Target> = emptyMap(),
)

val BuiltInPresets = listOf(
    Preset("normal", "Normal", PresetKind.NORMAL),
    Preset("home", "Home", PresetKind.HOME),
    Preset("away", "Away", PresetKind.AWAY),
)

/** [until] is when the app goes back to the normal week; null means not by itself. */
@Serializable data class ActivePreset(val id: String, val until: Long? = null)

/** Which of tado's three stored schedules holds a room's normal week and which its home day. */
@Serializable data class RoomSlots(val normal: Timetable, val home: Timetable)

/** What a room's schedules looked like before the app changed anything. */
@Serializable data class OriginalSchedules(val active: Timetable, val weeks: Map<Timetable, Week>)

enum class ChangeLasts(val label: String) {
    NEXT_CHANGE("until the next change"), ONE_HOUR("1 hour"), THREE_HOURS("3 hours"), UNTIL_UNDONE("until undone");

    fun termination() = when (this) {
        NEXT_CHANGE -> Termination.untilNextChange
        ONE_HOUR -> Termination.timer(3600)
        THREE_HOURS -> Termination.timer(3 * 3600)
        UNTIL_UNDONE -> Termination.untilUndone
    }
}

enum class WindowReaction { NONE, ON_TADO_NOTIFICATION, CHECK_REGULARLY }

@Serializable data class LogEntry(val at: Long, val text: String)

/** Everything the app remembers, including the last known room states so it opens without waiting. */
@Serializable data class AppState(
    val homes: List<HomeRef> = emptyList(),
    val homeId: Long? = null,
    val zones: List<Zone> = emptyList(),
    val zonesAt: Long = 0,
    val rooms: Map<Int, ZoneState> = emptyMap(),
    val roomsAt: Long = 0,
    val away: Boolean = false,
    val quota: Quota? = null,

    val slots: Map<Int, RoomSlots> = emptyMap(),
    val normalWeeks: Map<Int, Week> = emptyMap(),
    val homeDays: Map<Int, Day> = emptyMap(),
    /** Rooms whose home day has fully reached tado. */
    val homeDaysWritten: Set<Int> = emptySet(),
    /** True from the moment rooms start moving to their home day until all are back on the normal week. */
    val onHomeSlots: Boolean = false,
    val originals: Map<Int, OriginalSchedules> = emptyMap(),
    val awayConfigs: Map<Int, JsonObject> = emptyMap(),

    val customPresets: List<Preset> = emptyList(),
    val active: ActivePreset = ActivePreset("normal"),
    /** Set while a preset is being applied; still set afterwards if that was interrupted. */
    val unfinished: ActivePreset? = null,

    val changeLasts: ChangeLasts = ChangeLasts.NEXT_CHANGE,
    val windowReaction: WindowReaction = WindowReaction.NONE,
    /** Rooms the app itself turned off because of a window, and until when. */
    val windowOffUntil: Map<Int, Long> = emptyMap(),
    val log: List<LogEntry> = emptyList(),
) {
    val radiators get() = zones.filter { it.isHeating }
    val presets get() = BuiltInPresets + customPresets
    val homeDayReady get() = radiators.isNotEmpty() && radiators.all { it.id in homeDays }
    val schedulesLoaded get() = radiators.isNotEmpty() && radiators.all { it.id in slots }
    fun preset(id: String) = presets.find { it.id == id } ?: BuiltInPresets[0]
}
