package dk.somi.radiators.ui

import android.app.Application
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dk.somi.radiators.App
import dk.somi.radiators.data.ApiException
import dk.somi.radiators.data.Day
import dk.somi.radiators.data.DeviceCode
import dk.somi.radiators.data.NotLoggedInException
import dk.somi.radiators.data.RateLimitException
import dk.somi.radiators.data.Repository
import dk.somi.radiators.data.Target
import dk.somi.radiators.data.UserMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import java.io.IOException

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App
    private val repo = app.repo
    val state = repo.state
    val loggedIn = app.auth.loggedIn

    private val _busy = MutableStateFlow(0)
    /** Number of operations under way. */
    val busy: StateFlow<Int> = _busy

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    /** Slider positions that haven't reached tado yet. */
    private val _pending = MutableStateFlow<Map<Int, Target>>(emptyMap())
    val pending: StateFlow<Map<Int, Target>> = _pending
    private val sends = mutableMapOf<Int, Job>()

    /** Schedule edits that haven't been saved, kept while moving around in the app. */
    val drafts = mutableStateMapOf<String, Day>()

    private val _login = MutableStateFlow<DeviceCode?>(null)
    val login: StateFlow<DeviceCode?> = _login
    private var loginJob: Job? = null

    /** Runs [block] to the end even if the app is closed meanwhile, and shows what went wrong. */
    fun act(done: String? = null, block: suspend Repository.() -> Unit): Job = app.scope.launch {
        _busy.update { it + 1 }
        try {
            repo.block()
            if (done != null) messageChannel.send(done)
        } catch (e: Exception) {
            messageChannel.send(describe(e))
        } finally {
            _busy.update { it - 1 }
        }
    }

    private fun describe(e: Exception): String = when (e) {
        is RateLimitException ->
            "tado's daily request limit is used up" + (e.resetAt?.let { ". It resets ${whenText(it)}" } ?: "")
        is NotLoggedInException -> "Your tado login has expired. Please log in again"
        is UserMessage, is ApiException -> e.message!!
        is IOException -> "Can't reach tado. Check your connection"
        is SerializationException -> "tado sent an answer the app doesn't understand"
        else -> "Unexpected error: ${e.message ?: e.javaClass.simpleName}"
    }

    /** On returning to the app; skipped when the data is fresh, to save requests. */
    fun onOpened() {
        if (loggedIn.value && System.currentTimeMillis() - state.value.roomsAt > 60_000) act { refresh() }
    }

    fun drag(zone: Int, target: Target) {
        sends.remove(zone)?.cancel()
        _pending.update { it + (zone to target) }
    }

    /** Waits a moment, so nudging a slider a few times costs one request. */
    fun release(zone: Int) {
        val target = _pending.value[zone] ?: return
        sends[zone] = viewModelScope.launch {
            delay(600)
            act { setRoom(zone, target) }.join()
            _pending.update { if (it[zone] == target) it - zone else it }
        }
    }

    override fun onCleared() {
        // Closing the app right after moving a slider must not lose the change.
        val unsent = sends.filterValues { it.isActive }.keys.mapNotNull { zone -> _pending.value[zone]?.let { zone to it } }
        unsent.forEach { (zone, target) -> act { setRoom(zone, target) } }
    }

    fun startLogin(openPage: (String) -> Unit) {
        loginJob?.cancel()
        loginJob = viewModelScope.launch {
            try {
                val device = app.auth.startLogin()
                _login.value = device
                openPage(device.url)
                if (app.auth.awaitLogin(device)) act { onLoggedIn() }
                else messageChannel.send("The login wasn't completed in time. Please try again")
            } catch (e: IOException) {
                messageChannel.send(describe(e))
            } catch (e: ApiException) {
                messageChannel.send(describe(e))
            } finally {
                _login.value = null
            }
        }
    }

    fun cancelLogin() {
        loginJob?.cancel()
    }

    fun logOut() {
        app.scope.launch { app.auth.logOut() }
    }
}
