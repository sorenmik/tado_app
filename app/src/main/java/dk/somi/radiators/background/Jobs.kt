package dk.somi.radiators.background

import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dk.somi.radiators.App
import dk.somi.radiators.data.ApiException
import dk.somi.radiators.data.NotLoggedInException
import dk.somi.radiators.data.Scheduler
import dk.somi.radiators.data.UserMessage
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

class JobScheduler(private val context: Context) : Scheduler {
    private val work get() = WorkManager.getInstance(context)

    override fun presetEndsAt(time: Long?) {
        if (time == null) {
            work.cancelUniqueWork(PRESET_END)
            return
        }
        val wait = (time - System.currentTimeMillis()).coerceAtLeast(0)
        work.enqueueUniqueWork(
            PRESET_END, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<PresetEndWorker>()
                .setInitialDelay(wait, TimeUnit.MILLISECONDS).setConstraints(online).build(),
        )
    }

    override fun checkWindowsRegularly(enabled: Boolean) {
        if (!enabled) {
            work.cancelUniqueWork(WINDOW_POLL)
            return
        }
        work.enqueueUniquePeriodicWork(
            WINDOW_POLL, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WindowWorker>(15, TimeUnit.MINUTES).setConstraints(online).build(),
        )
    }

    fun checkWindowsNow(notificationText: String) {
        val request = OneTimeWorkRequestBuilder<WindowWorker>()
            .setInputData(workDataOf(WindowWorker.HINT to notificationText)).setConstraints(online)
        // Older versions would need a foreground service for this; there it runs as a normal job.
        if (Build.VERSION.SDK_INT >= 31) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        work.enqueueUniqueWork("window-now", ExistingWorkPolicy.APPEND_OR_REPLACE, request.build())
    }

    fun keepLoginAlive() {
        work.enqueueUniquePeriodicWork(
            "keep-login", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<KeepLoginWorker>(7, TimeUnit.DAYS).setConstraints(online).build(),
        )
    }

    private companion object {
        const val PRESET_END = "preset-end"
        const val WINDOW_POLL = "window-poll"
    }
}

/** Goes back to the normal week when a preset's end time has come. */
class PresetEndWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = attempt { (applicationContext as App).repo.endPreset() }
}

/** Without this the login expires after 30 days of not opening the app, for example over summer. */
class KeepLoginWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = attempt { (applicationContext as App).auth.keepAlive() }
}

class WindowWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = (applicationContext as App).repo
        val hint = inputData.getString(HINT)
        return attempt {
            val paused = repo.reactToOpenWindows(hint)
            if (hint != null && paused.isEmpty()) {
                // The notification can arrive before tado's own data is up to date.
                delay(20_000)
                if (repo.reactToOpenWindows(hint).isEmpty()) {
                    repo.log("tado sent a notification, but no room needed pausing")
                }
            }
        }
    }

    companion object {
        const val HINT = "hint"
    }
}

/**
 * Runs [block] to the end even when Android stops the job: a preset must not be left half applied, and going
 * back to Normal cancels the very job that does it.
 * Tries again later when offline or when tado is unavailable, and gives up when the user has to act.
 */
private suspend fun CoroutineWorker.attempt(block: suspend () -> Unit): androidx.work.ListenableWorker.Result =
    try {
        withContext(NonCancellable) { block() }
        androidx.work.ListenableWorker.Result.success()
    } catch (_: IOException) {
        androidx.work.ListenableWorker.Result.retry()
    } catch (e: ApiException) {
        (applicationContext as App).repo.log("Background job: ${e.message}")
        androidx.work.ListenableWorker.Result.retry()
    } catch (e: UserMessage) {
        (applicationContext as App).repo.log("Background job: ${e.message}")
        androidx.work.ListenableWorker.Result.retry()
    } catch (_: NotLoggedInException) {
        androidx.work.ListenableWorker.Result.failure()
    }
