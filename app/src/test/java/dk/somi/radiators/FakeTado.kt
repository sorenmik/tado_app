package dk.somi.radiators

import dk.somi.radiators.data.AppJson
import dk.somi.radiators.data.Block
import dk.somi.radiators.data.Repository
import dk.somi.radiators.data.Scheduler
import dk.somi.radiators.data.Step
import dk.somi.radiators.data.TadoApi
import dk.somi.radiators.data.TadoAuth
import dk.somi.radiators.data.Timetable
import dk.somi.radiators.data.Tokens
import dk.somi.radiators.data.Week
import dk.somi.radiators.data.toBlocks
import dk.somi.radiators.data.toWeek
import dk.somi.radiators.data.writeJson
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** A small tado: remembers schedules, overlays and windows, and rotates refresh tokens like the real one. */
class FakeTado : Dispatcher() {
    class Room(val name: String, var active: Timetable, val weeks: MutableMap<Timetable, MutableMap<String, List<Step>>>) {
        var overlay: String? = null
        var windowDetected = false
        var windowMode = false
    }

    val rooms = linkedMapOf(
        1 to Room("Living room", Timetable.THREE_DAY, mutableMapOf(
            Timetable.ONE_DAY to mutableMapOf("MONDAY_TO_SUNDAY" to listOf(Step(0, 5.0))),
            Timetable.THREE_DAY to mutableMapOf(
                "MONDAY_TO_FRIDAY" to WEEKDAY, "SATURDAY" to SATURDAY, "SUNDAY" to listOf(Step(0, 16.0)),
            ),
            Timetable.SEVEN_DAY to Timetable.SEVEN_DAY.days.associateWith { listOf(Step(0, 7.0)) }.toMutableMap(),
        )),
        2 to Room("Bathroom", Timetable.ONE_DAY, mutableMapOf(
            Timetable.ONE_DAY to mutableMapOf("MONDAY_TO_SUNDAY" to BATHROOM),
            Timetable.THREE_DAY to Timetable.THREE_DAY.days.associateWith { listOf(Step(0, 6.0)) }.toMutableMap(),
            Timetable.SEVEN_DAY to Timetable.SEVEN_DAY.days.associateWith { listOf(Step(0, 8.0)) }.toMutableMap(),
        )),
    )
    var presence = "HOME"
    var generation = "PRE_LINE_X"
    var activateWorks = true
    var flagInOverview = true
    var remaining = 1000
    var refreshToken = "refresh0"
    var accessToken = "access0"
    var refreshes = 0
    var refreshAnswer: MockResponse? = null
    /** Answers the next request whose "METHOD path" matches with this code. */
    var failOnce: Pair<Regex, Int>? = null
    val calls = CopyOnWriteArrayList<String>()
    val writes get() = calls.filter { !it.startsWith("GET") }

    val server = MockWebServer().also { it.dispatcher = this; it.start() }
    val url = server.url("/").toString().trimEnd('/')

    fun snapshot(): Map<Int, Pair<Timetable, Map<Timetable, Week>>> =
        rooms.mapValues { (_, r) -> r.active to r.weeks.mapValues { it.value.toMap() } }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val body = request.body.readUtf8()
        if (request.path == "/oauth2/token") return synchronized(this) { token(body) }
        val path = request.path!!.removePrefix("/api/v2")
        val call = "${request.method} $path"
        if (request.getHeader("Authorization") != "Bearer $accessToken") return MockResponse().setResponseCode(401)
        calls += call
        val headers = MockResponse()
            .setHeader("ratelimit", "\"perday\";r=$remaining" + if (remaining == 0) ";t=60" else "")
            .setHeader("ratelimit-policy", "\"perday\";q=1000;w=86400")
        if (remaining == 0) return headers.setResponseCode(429)
        remaining--
        failOnce?.let { (match, code) ->
            if (match.containsMatchIn(call)) { failOnce = null; return headers.setResponseCode(code) }
        }
        val answer = synchronized(this) { answer(request.method!!, path.removePrefix("/homes/9"), body) }
            ?: return headers.setResponseCode(404)
        return if (answer.isEmpty()) headers.setResponseCode(204) else headers.setBody(answer)
    }

    private fun token(body: String): MockResponse {
        refreshAnswer?.let { return it }
        if (!body.contains("refresh_token=$refreshToken")) return MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}""")
        refreshes++
        refreshToken = "refresh$refreshes"
        accessToken = "access$refreshes"
        return MockResponse().setBody("""{"access_token":"$accessToken","refresh_token":"$refreshToken","expires_in":599}""")
    }

    private fun stateOf(room: Room, flag: Boolean = true): String {
        val window = if (room.windowMode) """{"remainingTimeInSeconds":900}""" else "null"
        val detected = if (flag && room.windowDetected) ""","openWindowDetected":true""" else ""
        val off = room.windowMode || room.overlay?.contains("OFF") == true
        val setting = if (off) """{"type":"HEATING","power":"OFF"}""" else """{"type":"HEATING","power":"ON","temperature":{"celsius":20.0}}"""
        return """{"setting":$setting,"overlay":${room.overlay},"openWindow":$window$detected}"""
    }

    private fun answer(method: String, path: String, body: String): String? {
        when ("$method ${path.substringBefore('?')}") {
            "GET /me" -> return """{"homes":[{"id":9,"name":"Home"}]}"""
            "GET " -> return """{"id":9,"name":"Home","generation":"$generation"}"""
            "GET /state" -> return """{"presence":"$presence"}"""
            "PUT /presenceLock" -> { presence = if ("AWAY" in body) "AWAY" else "HOME"; return "" }
            "GET /zones" -> return rooms.entries.joinToString(",", "[", ""","type":"HOT_WATER"}]""".let { """,{"id":0,"name":"Water"$it""" }) { (id, r) ->
                """{"id":$id,"name":"${r.name}","type":"HEATING","openWindowDetection":{"supported":true,"enabled":true,"timeoutInSeconds":900}}"""
            }
            "GET /zoneStates" -> return rooms.entries.joinToString(",", """{"zoneStates":{""", "}}") { (id, r) -> "\"$id\":${stateOf(r, flagInOverview)}" }
            "DELETE /overlay" -> { path.substringAfter("rooms=").split(",").forEach { rooms.getValue(it.toInt()).overlay = null }; return "" }
            "POST /overlay" -> {
                AppJson.decodeFromString<dk.somi.radiators.data.RoomOverlays>(body).overlays
                    .forEach { rooms.getValue(it.room).overlay = AppJson.encodeToString(it.overlay) }
                return ""
            }
        }
        val (id, rest) = Regex("""/zones/(\d+)(/.*)""").matchEntire(path)?.destructured ?: return null
        val room = rooms[id.toInt()] ?: return null
        when ("$method $rest") {
            "GET /state" -> return stateOf(room)
            "PUT /overlay" -> { room.overlay = body; return body }
            "POST /state/openWindow/activate" -> { if (activateWorks && room.windowDetected) room.windowMode = true; return "" }
            "DELETE /state/openWindow" -> { room.windowMode = false; return "" }
            "GET /schedule/activeTimetable" -> return """{"id":${room.active.id},"type":"${room.active}"}"""
            "PUT /schedule/activeTimetable" -> { room.active = Timetable.byId(Regex("\\d").find(body)!!.value.toInt()); return body }
        }
        val (slot, day) = Regex("""/schedule/timetables/(\d)/blocks/?(\w*)""").matchEntire(rest)?.destructured ?: return null
        val week = room.weeks.getValue(Timetable.byId(slot.toInt()))
        if (method == "GET") return AppJson.encodeToString(week.flatMap { (type, steps) -> steps.toBlocks(type) })
        check(day in week) { "$day doesn't belong in timetable $slot" }
        week[day] = AppJson.decodeFromString<List<Block>>(body).toWeek().getValue(day)
        return body
    }

    companion object {
        val WEEKDAY = listOf(Step(0, 17.0), Step(420, 21.0), Step(480, 17.0))
        val SATURDAY = listOf(Step(0, 17.0), Step(540, 21.5), Step(1380, 17.0))
        val BATHROOM = listOf(Step(0, 19.0), Step(360, 23.0))
    }
}

class FakeScheduler : Scheduler {
    var endsAt: Long? = null
    var polling = false
    override fun presetEndsAt(time: Long?) { endsAt = time }
    override fun checkWindowsRegularly(enabled: Boolean) { polling = enabled }
}

/** The app's data layer on a temporary folder, logged in to a [FakeTado]. */
class Phone(val dir: File, val tado: FakeTado) {
    var time = 1_800_000_000_000L
    val scheduler = FakeScheduler()
    private val http = OkHttpClient()
    private val loginFile = File(dir, "login.json").also {
        if (!it.exists()) it.writeJson(Tokens(tado.accessToken, tado.refreshToken, time + 600_000))
    }
    var auth = TadoAuth(http, tado.url, loginFile) { time }
    var api = TadoApi(http, tado.url, auth) { time }
    var repo = newRepo()
    val state get() = repo.state.value

    private fun newRepo() = Repository(File(dir, "state.json"), api, scheduler) { time }

    fun restart() {
        auth = TadoAuth(http, tado.url, loginFile) { time }
        api = TadoApi(http, tado.url, auth) { time }
        repo = newRepo()
    }
}
