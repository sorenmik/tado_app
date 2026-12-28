package dk.somi.radiators

import android.app.Application
import dk.somi.radiators.background.JobScheduler
import dk.somi.radiators.data.Repository
import dk.somi.radiators.data.TadoApi
import dk.somi.radiators.data.TadoAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class App : Application() {
    /** Outlives the screen, so closing the app doesn't cut a change off halfway. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val http by lazy {
        OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    }
    val auth by lazy { TadoAuth(http, BuildConfig.LOGIN_URL, File(noBackupFilesDir, "login.json")) }
    val repo by lazy {
        Repository(File(noBackupFilesDir, "state.json"), TadoApi(http, BuildConfig.API_URL, auth), JobScheduler(this))
    }

    override fun onCreate() {
        super.onCreate()
        JobScheduler(this).keepLoginAlive()
    }
}
