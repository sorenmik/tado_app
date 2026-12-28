package dk.somi.radiators.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** tado leaves out empty fields and adds new ones without notice, so decoding is lenient. */
val AppJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
}

@Serializable data class Me(val homes: List<HomeRef> = emptyList())
@Serializable data class HomeRef(val id: Long, val name: String = "")

/** Only the fields the app needs; the full answer also holds the postal address. */
@Serializable data class HomeInfo(val id: Long, val name: String = "", val generation: String? = null)

@Serializable data class HomeState(val presence: String = "HOME")

@Serializable data class Zone(
    val id: Int,
    val name: String = "",
    val type: String = "",
    val openWindowDetection: OpenWindowDetection? = null,
) {
    val isHeating get() = type == "HEATING"
}

@Serializable data class OpenWindowDetection(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val timeoutInSeconds: Int = 900,
)

@Serializable data class Temperature(val celsius: Double)

@Serializable data class Setting(
    val type: String = "HEATING",
    val power: String = "ON",
    val temperature: Temperature? = null,
) {
    /** Target in °C, or null when the room is off. */
    val celsius: Double? get() = if (power == "OFF") null else temperature?.celsius

    companion object {
        fun of(celsius: Double?) =
            if (celsius == null) Setting(power = "OFF") else Setting(temperature = Temperature(celsius))
    }
}

@Serializable data class Termination(
    val typeSkillBasedApp: String? = null,
    val durationInSeconds: Int? = null,
    val expiry: String? = null,
    val projectedExpiry: String? = null,
) {
    companion object {
        val untilUndone = Termination("MANUAL")
        val untilNextChange = Termination("TADO_MODE")
        fun timer(seconds: Int) = Termination("TIMER", seconds)
    }
}

@Serializable data class Overlay(val setting: Setting, val termination: Termination? = null)
@Serializable data class RoomOverlay(val room: Int, val overlay: Overlay)
@Serializable data class RoomOverlays(val overlays: List<RoomOverlay>)

@Serializable data class OpenWindow(val expiry: String? = null, val remainingTimeInSeconds: Int? = null)
@Serializable data class NextChange(val start: String, val setting: Setting? = null)
@Serializable data class Link(val state: String = "ONLINE")
@Serializable data class Percentage(val percentage: Double = 0.0)
@Serializable data class Activity(val heatingPower: Percentage? = null)
@Serializable data class Sensors(val insideTemperature: Temperature? = null, val humidity: Percentage? = null)

@Serializable data class ZoneState(
    val setting: Setting? = null,
    val overlay: Overlay? = null,
    val openWindow: OpenWindow? = null,
    val openWindowDetected: Boolean = false,
    val nextScheduleChange: NextChange? = null,
    val link: Link? = null,
    val activityDataPoints: Activity? = null,
    val sensorDataPoints: Sensors? = null,
)

@Serializable data class ZoneStates(val zoneStates: Map<Int, ZoneState> = emptyMap())

@Serializable data class TimetableRef(val id: Int)

@Serializable data class Block(
    val dayType: String,
    val start: String,
    val end: String,
    val geolocationOverride: Boolean = false,
    val setting: Setting,
)

@Serializable data class Quota(val limit: Int?, val remaining: Int?, val resetAt: Long?)
