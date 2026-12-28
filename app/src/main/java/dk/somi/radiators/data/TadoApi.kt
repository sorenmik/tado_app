package dk.somi.radiators.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

open class ApiException(val code: Int, message: String) : Exception(message)
class RateLimitException(val resetAt: Long?) : ApiException(429, "Daily request limit reached")
class NotLoggedInException : Exception("Not logged in")

/** The part of tado's web API (V3+ and older) that the app uses. Each call costs one request of the daily quota. */
class TadoApi(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val auth: TadoAuth,
    private val now: () -> Long = System::currentTimeMillis,
) {
    var onQuota: (Quota) -> Unit = {}

    suspend fun me(): Me = get("/me")
    suspend fun home(home: Long): HomeInfo = get("/homes/$home")
    suspend fun homeState(home: Long): HomeState = get("/homes/$home/state")
    suspend fun zones(home: Long): List<Zone> = get("/homes/$home/zones")
    suspend fun zoneStates(home: Long): Map<Int, ZoneState> = get<ZoneStates>("/homes/$home/zoneStates").zoneStates
    suspend fun zoneState(home: Long, zone: Int): ZoneState = get("/homes/$home/zones/$zone/state")

    suspend fun setPresence(home: Long, away: Boolean) {
        call("PUT", "/homes/$home/presenceLock", """{"homePresence":"${if (away) "AWAY" else "HOME"}"}""")
    }

    suspend fun setOverlay(home: Long, zone: Int, overlay: Overlay): Overlay =
        AppJson.decodeFromString(call("PUT", "/homes/$home/zones/$zone/overlay", AppJson.encodeToString(overlay)))

    suspend fun setOverlays(home: Long, overlays: List<RoomOverlay>) {
        call("POST", "/homes/$home/overlay", AppJson.encodeToString(RoomOverlays(overlays)))
    }

    suspend fun clearOverlays(home: Long, zones: Collection<Int>) {
        call("DELETE", "/homes/$home/overlay?rooms=${zones.joinToString(",")}")
    }

    suspend fun activeTimetable(home: Long, zone: Int): Timetable =
        Timetable.byId(get<TimetableRef>("/homes/$home/zones/$zone/schedule/activeTimetable").id)

    suspend fun setActiveTimetable(home: Long, zone: Int, timetable: Timetable) {
        call("PUT", "/homes/$home/zones/$zone/schedule/activeTimetable", """{"id":${timetable.id}}""")
    }

    suspend fun week(home: Long, zone: Int, timetable: Timetable): Week =
        get<List<Block>>("/homes/$home/zones/$zone/schedule/timetables/${timetable.id}/blocks").toWeek()

    suspend fun setDay(home: Long, zone: Int, timetable: Timetable, dayType: String, day: Day) {
        call(
            "PUT", "/homes/$home/zones/$zone/schedule/timetables/${timetable.id}/blocks/$dayType",
            AppJson.encodeToString(day.toBlocks(dayType)),
        )
    }

    suspend fun awayConfiguration(home: Long, zone: Int): JsonObject =
        get("/homes/$home/zones/$zone/schedule/awayConfiguration")

    suspend fun setAwayConfiguration(home: Long, zone: Int, config: JsonObject) {
        call("PUT", "/homes/$home/zones/$zone/schedule/awayConfiguration", config.toString())
    }

    suspend fun setWindowDetection(home: Long, zone: Int, enabled: Boolean, timeoutInSeconds: Int) {
        call(
            "PUT", "/homes/$home/zones/$zone/openWindowDetection",
            """{"enabled":$enabled,"timeoutInSeconds":$timeoutInSeconds}""",
        )
    }

    /** Only has an effect while tado itself reports an open window in the room. */
    suspend fun activateOpenWindow(home: Long, zone: Int) {
        call("POST", "/homes/$home/zones/$zone/state/openWindow/activate")
    }

    suspend fun cancelOpenWindow(home: Long, zone: Int) {
        call("DELETE", "/homes/$home/zones/$zone/state/openWindow")
    }

    private suspend inline fun <reified T> get(path: String): T = AppJson.decodeFromString(call("GET", path))

    private suspend fun call(method: String, path: String, json: String? = null): String {
        val token = auth.accessToken()
        val first = send(method, path, json, token)
        val (code, body) = if (first.first == 401) send(method, path, json, auth.accessToken(rejected = token)) else first
        if (code in 200..299) return body
        if (code == 401) throw NotLoggedInException()
        throw ApiException(code, "tado answered $code to $method ${path.substringBefore('?')}")
    }

    private suspend fun send(method: String, path: String, json: String?, token: String): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val body: RequestBody? = when {
                json != null -> json.toRequestBody(JSON)
                method == "POST" || method == "PUT" -> ByteArray(0).toRequestBody()
                else -> null
            }
            val request = Request.Builder().url("$baseUrl/api/v2$path").method(method, body)
                .header("Authorization", "Bearer $token").build()
            http.newCall(request).execute().use { response ->
                val quota = parseQuota(response.header("ratelimit"), response.header("ratelimit-policy"), now())
                quota?.let(onQuota)
                if (response.code == 429) throw RateLimitException(quota?.resetAt)
                response.code to response.body!!.string()
            }
        }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

/** Reads headers such as `ratelimit: "perday";r=123;t=4500` and `ratelimit-policy: "perday";q=1000;w=86400`. */
fun parseQuota(rateLimit: String?, policy: String?, now: Long): Quota? {
    fun String?.number(key: String) = this?.let { Regex("""\b$key=(\d+)""").find(it)?.groupValues?.get(1)?.toInt() }
    if (rateLimit == null && policy == null) return null
    return Quota(
        limit = policy.number("q"),
        remaining = rateLimit.number("r"),
        resetAt = rateLimit.number("t")?.let { now + it * 1000L },
    )
}
