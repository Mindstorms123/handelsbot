package app.handelsbot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/**
 * Hält die App während einer laufenden Anmeldung im Vordergrund-Status.
 *
 * Android 15+ sperrt Apps im Hintergrund das Netz. Wechselt man zum Bestätigen in den
 * Browser, würde die CLI sonst mitten im Device-Code-Login abbrechen. Der Dienst tut
 * selbst nichts, er zeigt nur die Benachrichtigung und endet, sobald der Login fertig ist.
 */
class KeepAliveService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Anmeldung", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Anmeldung bei Scalable läuft …")
            .setContentText("Im Browser bestätigen, danach zurück zum Handelsbot.")
            .setOngoing(true)
            .build()
        startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "anmeldung"
        private const val ID = 1

        fun start(context: Context) =
            context.startForegroundService(Intent(context, KeepAliveService::class.java))

        fun stop(context: Context) =
            context.stopService(Intent(context, KeepAliveService::class.java))
    }
}
