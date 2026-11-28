package app.handelsbot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

object Notifier {
    private const val TRADES = "simulation"
    private const val LOGIN = "anmeldung_erinnerung"

    private fun manager(context: Context): NotificationManager {
        val m = context.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(TRADES, "Simulierte Orders", NotificationManager.IMPORTANCE_DEFAULT))
        m.createNotificationChannel(NotificationChannel(LOGIN, "Anmeldung erneuern", NotificationManager.IMPORTANCE_DEFAULT))
        return m
    }

    private fun show(context: Context, channel: String, id: Int, title: String, text: String) {
        if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        manager(context).notify(id, Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_menu_sort_by_size)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }

    fun trade(context: Context, title: String, text: String) =
        show(context, TRADES, (System.currentTimeMillis() % 100_000).toInt() + 100, title, text)

    fun login(context: Context, text: String) = show(context, LOGIN, 2, "Handelsbot: Anmeldung nötig", text)
}
