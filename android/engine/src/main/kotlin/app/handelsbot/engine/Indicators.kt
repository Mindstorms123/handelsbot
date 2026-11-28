package app.handelsbot.engine

object Indicators {

    /** Einfacher Durchschnitt der letzten n Werte, null wenn zu wenige Daten. */
    fun sma(values: List<Double>, n: Int): Double? =
        if (n <= 0 || values.size < n) null else values.takeLast(n).average()

    /**
     * RSI nach Wilder über `period` Tage. Braucht mindestens period + 1 Kurse.
     * 100 = nur gestiegen, 0 = nur gefallen. Bei RSI(2) reichen ~20 Tageskurse für einen stabilen Wert.
     */
    fun rsi(closes: List<Double>, period: Int): Double? {
        if (period <= 0 || closes.size < period + 1) return null
        val changes = closes.zipWithNext { a, b -> b - a }
        var avgGain = changes.take(period).sumOf { maxOf(it, 0.0) } / period
        var avgLoss = changes.take(period).sumOf { maxOf(-it, 0.0) } / period
        for (change in changes.drop(period)) {
            avgGain = (avgGain * (period - 1) + maxOf(change, 0.0)) / period
            avgLoss = (avgLoss * (period - 1) + maxOf(-change, 0.0)) / period
        }
        if (avgLoss == 0.0) return if (avgGain == 0.0) 50.0 else 100.0
        val rs = avgGain / avgLoss
        return 100.0 - 100.0 / (1.0 + rs)
    }
}
