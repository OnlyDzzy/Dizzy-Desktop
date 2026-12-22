package dev.onlydzzy.dizzydesktop

import android.app.*
import android.content.Context
import android.content.Intent
import android.util.Log

class LinuxService : Service() {
    companion object {
        private const val CHANNEL = "linux"
        private var sessions = 0

        // Session starts and completions run on the main thread.
        fun acquire(context: Context) {
            sessions++
            try {
                context.startForegroundService(Intent(context, LinuxService::class.java))
            } catch (e: IllegalStateException) {
                Log.w("Dizzy", "Background service unavailable", e)
            }
        }

        fun release(context: Context) {
            if (--sessions == 0) context.stopService(Intent(context, LinuxService::class.java))
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Сеанс Linux", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Dizzy Desktop")
            .setContentText("Приложения Linux работают. Нажмите, чтобы вернуться.")
            .setOngoing(true).setContentIntent(open).build())
        if (sessions == 0) stopSelf(startId)
        return START_NOT_STICKY
    }
}
