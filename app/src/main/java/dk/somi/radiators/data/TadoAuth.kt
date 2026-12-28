package dk.somi.radiators.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

@Serializable data class Tokens(val access: String, val refresh: String, val expiresAt: Long)

@Serializable data class DeviceCode(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri_complete") val url: String,
    @SerialName("expires_in") val expiresIn: Int = 300,
    val interval: Int = 5,
)

@Serializable private data class TokenAnswer(
    @SerialName("access_token") val access: String,
    @SerialName("refresh_token") val refresh: String,
    @SerialName("expires_in") val expiresIn: Int = 600,
)

@Serializable private data class ErrorAnswer(val error: String = "")

/**
 * tado's device-code login for third-party apps.
 *
 * Every refresh hands out a new refresh token and kills the old one, so refreshing is serialised
 * and the new pair is on disk before anyone uses it.
 */
class TadoAuth(
    private val http: OkHttpClient,
    private val loginUrl: String,
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private var tokens: Tokens? = file.readJson<Tokens>()
    private val _loggedIn = MutableStateFlow(tokens != null)
    val loggedIn: StateFlow<Boolean> = _loggedIn

    suspend fun startLogin(): DeviceCode {
        val (code, body) = post("/oauth2/device_authorize", "client_id" to CLIENT_ID, "scope" to "offline_access")
        if (code != 200) throw ApiException(code, "tado's login page didn't respond as expected ($code)")
        return AppJson.decodeFromString(body)
    }

    /** Waits until the login is approved in the browser. Returns false when the code runs out. */
    suspend fun awaitLogin(device: DeviceCode): Boolean {
        val deadline = now() + device.expiresIn * 1000L
        var interval = device.interval
        while (now() < deadline) {
            delay(interval * 1000L)
            val (code, body) = try {
                post(
                    "/oauth2/token",
                    "client_id" to CLIENT_ID,
                    "device_code" to device.deviceCode,
                    "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                )
            } catch (_: IOException) {
                continue // The network often drops for a moment while switching to the browser.
            }
            if (code == 200) {
                mutex.withLock { save(body) }
                return true
            }
            when (errorOf(body)) {
                "slow_down" -> interval += 5
                "expired_token", "access_denied" -> return false
            }
        }
        return false
    }

    /** A valid access token. Pass the token tado just turned down as [rejected] to force a new one. */
    suspend fun accessToken(rejected: String? = null): String = mutex.withLock {
        val current = tokens ?: throw NotLoggedInException()
        if (current.access != rejected && now() < current.expiresAt - 30_000) return current.access
        refresh(current)
    }

    /** Refresh tokens die after 30 unused days; the weekly keep-alive job calls this. */
    suspend fun keepAlive() = mutex.withLock { tokens?.let { refresh(it) } }

    suspend fun logOut() = mutex.withLock { clear() }

    private suspend fun refresh(current: Tokens): String {
        val (code, body) = post(
            "/oauth2/token",
            "client_id" to CLIENT_ID,
            "grant_type" to "refresh_token",
            "refresh_token" to current.refresh,
        )
        if (code == 200) return save(body).access
        if (code == 401 || (code == 400 && errorOf(body) == "invalid_grant")) {
            clear()
            throw NotLoggedInException()
        }
        throw ApiException(code, "tado's login server returned an error ($code)")
    }

    private fun save(body: String): Tokens {
        val answer = AppJson.decodeFromString<TokenAnswer>(body)
        val fresh = Tokens(answer.access, answer.refresh, now() + answer.expiresIn * 1000L)
        file.writeJson(fresh)
        tokens = fresh
        _loggedIn.value = true
        return fresh
    }

    private fun clear() {
        file.delete()
        tokens = null
        _loggedIn.value = false
    }

    private fun errorOf(body: String) =
        runCatching { AppJson.decodeFromString<ErrorAnswer>(body).error }.getOrDefault("")

    private suspend fun post(path: String, vararg fields: Pair<String, String>): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val form = FormBody.Builder().apply { fields.forEach { add(it.first, it.second) } }.build()
            http.newCall(Request.Builder().url(loginUrl + path).post(form).build()).execute()
                .use { it.code to it.body!!.string() }
        }

    companion object {
        /** The public client ID tado publishes for hobby and open-source projects. */
        const val CLIENT_ID = "1bb50063-6b0c-4d11-bd99-387f4a91cc46"
    }
}
