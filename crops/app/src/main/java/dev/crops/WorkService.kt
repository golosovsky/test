package dev.crops

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Keeps the app running while it exports or compresses, also minimized or with the screen off: Android's foreground
 * service for media processing, with FFmpeg's progress in its notification. It does none of the work itself; the export
 * thread runs as before and goes on without this protection if Android refuses it.
 */
class WorkService : Service() {
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (title == null) { stopSelf(); return START_NOT_STICKY }
        runCatching {
            // Not through ServiceCompat: it drops this type (Android 15's), and Android then refuses the service.
            startForeground(RUNNING, running(this), if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else 0)
            if (awake == null) awake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "crops:work").apply { acquire(LIMIT_MS) } // FFmpeg would sleep with the screen
        }.onSuccess { Log.i(TAG, "background work: protected") }.onFailure { Log.w(TAG, "background work: not protected, Android refused", it) }
        return START_NOT_STICKY
    }

    /** Android's limit for this kind of service (6 hours a day): the service must go, the work may go on. */
    override fun onTimeout(startId: Int, fgsType: Int) { Log.w(TAG, "background work: Android's time limit reached"); stopSelf() }

    override fun onDestroy() { awake?.takeIf { it.isHeld }?.release(); awake = null; super.onDestroy() }

    companion object {
        private const val CHANNEL = "work"
        private const val RUNNING = 1
        private const val DONE = 2
        private const val LIMIT_MS = 6 * 3_600_000L

        /** What is running, for the whole app (a reopened window must not start a second job); null when idle. */
        @Volatile var title: String? = null
            private set
        private var percent = 0
        private var shownAt = 0L

        /** Call while the app is on screen: Android doesn't let work start from the background. */
        fun start(context: Context, what: String) {
            title = what; percent = 0
            val m = context.getSystemService(NotificationManager::class.java)
            m.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.work_channel), NotificationManager.IMPORTANCE_LOW))
            m.cancel(DONE)
            runCatching { context.startService(Intent(context, WorkService::class.java)) }.onFailure { Log.w(TAG, "background work: not protected", it) }
        }

        /** The next stage of the same work: the service stays, its notification starts over. */
        fun stage(context: Context, what: String) {
            title = what; percent = 0
            context.getSystemService(NotificationManager::class.java).notify(RUNNING, running(context))
        }

        /** At most twice a second: Android drops faster updates. */
        fun progress(context: Context, percent: Int) {
            val t = SystemClock.uptimeMillis()
            if (title == null || percent == this.percent || t - shownAt < 500) return
            this.percent = percent; shownAt = t
            context.getSystemService(NotificationManager::class.java).notify(RUNNING, running(context))
        }

        /** Done: [result] stays as a notification if the app is [away]. */
        fun finish(context: Context, result: String, away: Boolean) {
            title = null
            context.stopService(Intent(context, WorkService::class.java))
            context.getSystemService(NotificationManager::class.java).run {
                cancel(RUNNING)
                if (away) notify(DONE, base(context).setContentTitle(result).setAutoCancel(true).build())
            }
        }

        private fun running(context: Context) = base(context).setContentTitle(title).setContentText("$percent%")
            .setProgress(100, percent, false).setOngoing(true).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()

        /** Tapping it brings the app back as it was left. */
        private fun base(context: Context) = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_play)
            .setContentIntent(context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
            })
    }
}
