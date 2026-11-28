package app.handelsbot

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Einmal pro Tag gegen 17:45 (nach Xetra-Schluss, EIX handelt noch): Werte erfassen, Stop-Loss prüfen,
 * freitags die Rotationsentscheidung. Läuft als Android-Job: kein Dauerbetrieb, kein Wakelock,
 * und Android gibt der App während des Jobs Netz.
 */
class SimWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val now = ZonedDateTime.now(Simulator.ZONE)
        remindLogin()
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return Result.success()
        Simulator(applicationContext).check()
        return Result.success()
    }

    private fun remindLogin() {
        val until = Store.get(applicationContext).login.value.validUntil ?: return
        val left = Duration.between(Instant.now(), until)
        when {
            left.isNegative -> Notifier.login(applicationContext, "Die Anmeldung ist abgelaufen. Bitte in der App neu anmelden.")
            left < Duration.ofHours(30) -> Notifier.login(applicationContext, "Die Anmeldung läuft bald ab. Bitte in der App neu anmelden.")
        }
    }

    companion object {
        private const val NAME = "taegliche_pruefung_v2"
        private const val OLD_NAME = "taegliche_pruefung" // falsch geplantes Fenster aus 0.2.0
        val CHECK_TIME: LocalTime = LocalTime.of(17, 45)

        /**
         * Periodische Jobs laufen im Fenster [Start + Intervall − Flex, Start + Intervall].
         * Mit 24 h Intervall und 1 h Flex beginnt das Fenster also 23 h nach dem Start.
         * Damit es jeden Tag um 17:45 beginnt, wird der Start auf „nächstes 17:45, das mindestens
         * 23 h entfernt ist, minus 23 h“ gelegt. Ergebnis: Lauf täglich zwischen 17:45 und 18:45.
         */
        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(OLD_NAME)
            val now = ZonedDateTime.now(Simulator.ZONE)
            val lead = Duration.ofHours(23)
            var windowStart = now.with(CHECK_TIME)
            while (windowStart.isBefore(now.plus(lead))) windowStart = windowStart.plusDays(1)
            val delay = Duration.between(now, windowStart).minus(lead)
            val request = PeriodicWorkRequestBuilder<SimWorker>(24, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .setInitialDelay(delay.toMinutes(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)

            // Liegt 17:45 heute noch vor dem ersten periodischen Fenster: einmal zusätzlich heute laufen
            val today = now.with(CHECK_TIME)
            if (today.isAfter(now)) {
                wm.enqueueUniqueWork("heute_${today.toLocalDate()}", ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<SimWorker>()
                        .setInitialDelay(Duration.between(now, today).toMinutes(), TimeUnit.MINUTES)
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .build())
            }
        }
    }
}
