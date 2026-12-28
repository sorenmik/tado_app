package dk.somi.radiators.background

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dk.somi.radiators.App
import dk.somi.radiators.BuildConfig
import dk.somi.radiators.data.WindowReaction

/**
 * tado detects open windows for free and sends a notification; only the reaction costs money.
 * This listens for that notification and does the reaction. The text is only used to find the
 * room name: whether a window is really open is always asked from tado, so the language and the
 * exact wording don't matter.
 */
class WindowNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != BuildConfig.TADO_APP) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val app = application as App
        if (app.repo.state.value.windowReaction != WindowReaction.ON_TADO_NOTIFICATION) return
        val extras = sbn.notification.extras
        val text = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT)
            .mapNotNull { extras.getCharSequence(it)?.toString() }.distinct().joinToString(" ")
        JobScheduler(app).checkWindowsNow(text.take(1000))
    }

    companion object {
        fun isAllowed(context: Context): Boolean {
            val allowed = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            return allowed.split(":").any { ComponentName.unflattenFromString(it)?.packageName == context.packageName }
        }
    }
}
