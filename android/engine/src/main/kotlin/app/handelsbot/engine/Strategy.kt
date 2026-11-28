package app.handelsbot.engine

import java.time.DayOfWeek
import kotlin.math.floor

/**
 * Entscheidungslogik des Bots. Rein funktional: gleiche Eingaben, gleiche Entscheidung.
 * App und Rückblick-Test rufen dieselbe Funktion auf.
 *
 * Zwei Strategien (Settings.strategy.kind):
 *  - DIP: kurze Rücksetzer im Aufwärtstrend kaufen (RSI(2) < 10), nach Erholung verkaufen. Haltedauer Tage.
 *  - ROTATION: immer den/die ETF(s) mit dem stärksten 6-Monats-Trend halten, freitags prüfen.
 *    Liegt kein ETF über seiner 40-Wochen-Linie, bleibt der Topf in Cash. Haltedauer Wochen bis Monate.
 * Beide: nur ganze Anteile, nur eigener Topf, Kostenbremse, Stop-Loss beim Broker.
 */
object Strategy {

    data class Report(
        val decisions: List<Decision>,
        /** Begründungen für die App-Anzeige („warum nichts gekauft?“). */
        val notes: List<String>,
    )

    /** Wie viele Positionen das Budget hergibt, ohne unter die Gratis-Grenze von 250 € zu fallen. */
    fun slotCount(settings: Settings): Int {
        val byBudget = floor(settings.budget / Fees.PRIME_FREE_FROM).toInt().coerceAtLeast(1)
        return byBudget.coerceIn(1, settings.maxPositions.coerceAtLeast(1))
    }

    /**
     * @param cash Cash des Bot-Topfs (nicht des ganzen Kontos!).
     * @param halted Verlust-Stopp aktiv: es wird nur noch verkauft, nicht gekauft.
     * @param forceRebalance Rotation auch an einem anderen Tag als Freitag prüfen (Knopf in der App).
     */
    fun decide(
        views: List<MarketView>,
        positions: List<Position>,
        cash: Double,
        settings: Settings,
        halted: Boolean,
        forceRebalance: Boolean = false,
    ): Report = when (settings.strategy.kind) {
        StrategyKind.DIP -> dip(views, positions, cash, settings, halted)
        StrategyKind.ROTATION -> rotation(views, positions, cash, settings, halted, forceRebalance)
    }

    // ─────────────────────────── DIP ───────────────────────────

    private fun dip(
        views: List<MarketView>, positions: List<Position>, cash: Double, settings: Settings, halted: Boolean,
    ): Report {
        val p = settings.strategy
        val byIsin = views.associateBy { it.instrument.isin }
        val decisions = mutableListOf<Decision>()
        val notes = mutableListOf<String>()
        val pot = Pot(cash, positions, settings)

        for (pos in positions) {
            val view = byIsin[pos.isin] ?: continue
            val exitSma = Indicators.sma(closesWithPrice(view), p.exitSmaDays)
            val reason = when {
                exitSma != null && view.price > exitSma -> "Erholt: Kurs über ${p.exitSmaDays}-Tage-Linie"
                pos.heldDays >= p.maxHoldDays -> "Zeitlimit: ${pos.heldDays} Handelstage gehalten"
                else -> null
            }
            if (reason != null) decisions += pot.sell(pos, view.price, reason)
        }

        if (halted) return Report(decisions, notes + "Verlust-Stopp aktiv: keine neuen Käufe.")

        data class Candidate(val view: MarketView, val rsi: Double)
        val candidates = views
            .filter { !pot.holds(it.instrument.isin) && trendOk(it, p) }
            .mapNotNull { v ->
                val rsi = Indicators.rsi(closesWithPrice(v), p.rsiPeriod) ?: return@mapNotNull null
                if (rsi < p.entryRsi) Candidate(v, rsi) else null
            }
            .sortedBy { it.rsi }
        if (candidates.isEmpty()) notes += "Kein ETF mit Rücksetzer im Aufwärtstrend."

        for (c in candidates) {
            if (pot.freeSlots <= 0) break
            pot.tryBuy(c.view, p.stopLossPct, "Rücksetzer im Aufwärtstrend (RSI(${p.rsiPeriod}) ${"%.1f".format(c.rsi)})", notes)
                ?.let { decisions += it }
        }
        return Report(decisions, notes)
    }

    // ───────────────────────── ROTATION ─────────────────────────

    private fun rotation(
        views: List<MarketView>, positions: List<Position>, cash: Double, settings: Settings, halted: Boolean,
        force: Boolean,
    ): Report {
        val p = settings.strategy
        val today = views.firstOrNull()?.daily?.lastOrNull()?.date
            ?: return Report(emptyList(), listOf("Keine Kursdaten."))
        if (!force && today.dayOfWeek != DayOfWeek.FRIDAY) {
            return Report(emptyList(), listOf("Rotation prüft freitags. Stop-Loss liegt beim Broker."))
        }
        val byIsin = views.associateBy { it.instrument.isin }
        val decisions = mutableListOf<Decision>()
        val notes = mutableListOf<String>()
        val pot = Pot(cash, positions, settings)

        fun momentum(v: MarketView): Double? {
            val w = v.weeklyCloses
            if (w.size <= p.momentumWeeks) return null
            return v.price / w[w.size - 1 - p.momentumWeeks] - 1
        }

        // Kandidaten: Aufwärtstrend, positive Stärke und mit dem Topf überhaupt kaufbar
        val eligible = views
            .mapNotNull { v -> momentum(v)?.let { m -> v to m } }
            .filter { (v, m) -> m > 0 && trendOk(v, p) && (pot.holds(v.instrument.isin) || pot.affordable(v)) }
            .sortedByDescending { it.second }
        val momOf = eligible.associate { it.first.instrument.isin to it.second }
        val targets = eligible.take(pot.slots).map { it.first.instrument.isin }.toSet()

        for (pos in positions) {
            val view = byIsin[pos.isin] ?: continue
            val m = momOf[pos.isin]
            when {
                m == null -> decisions += pot.sell(pos, view.price, "Trend gebrochen: unter 40-Wochen-Linie oder schwach")
                pos.isin in targets -> Unit
                else -> {
                    // Nur wechseln, wenn der beste Nicht-Gehaltene deutlich stärker ist
                    val challenger = eligible.firstOrNull { !pot.holds(it.first.instrument.isin) }
                    if (challenger != null && challenger.second - m > p.switchMarginPct) {
                        decisions += pot.sell(pos, view.price,
                            "Wechsel: ${challenger.first.instrument.name} stärker (${pct(challenger.second)} statt ${pct(m)})")
                    }
                }
            }
        }

        if (halted) return Report(decisions, notes + "Verlust-Stopp aktiv: keine neuen Käufe.")
        if (eligible.isEmpty()) notes += "Kein ETF im Aufwärtstrend: Topf bleibt in Cash."

        for ((view, m) in eligible) {
            if (pot.freeSlots <= 0) break
            if (pot.holds(view.instrument.isin)) continue
            pot.tryBuy(view, p.rotationStopLossPct, "Stärkster Trend: ${pct(m)} in ${p.momentumWeeks} Wochen", notes)
                ?.let { decisions += it }
        }
        return Report(decisions, notes)
    }

    // ───────────────────────── gemeinsam ─────────────────────────

    /** Buchhaltung des Bot-Topfs während einer Entscheidung (Verkäufe machen Geld und Plätze frei). */
    private class Pot(cash: Double, positions: List<Position>, private val settings: Settings) {
        private val hs = settings.costs.halfSpreadPct
        private val maxCost = when (settings.strategy.kind) {
            StrategyKind.DIP -> settings.costs.maxRoundTripCostPct
            StrategyKind.ROTATION -> settings.costs.rotationMaxRoundTripCostPct
        }
        val slots = slotCount(settings)
        private val held = positions.map { it.isin }.toMutableSet()
        private var cashAfter = cash
        private var invested = positions.sumOf { it.shares * it.entryPrice }

        val freeSlots get() = slots - held.size
        fun holds(isin: String) = isin in held

        /** Geld für die nächste Position: ein Slot-Anteil des Topfs, begrenzt durch Cash und Budget-Regel. */
        private fun slotMoney(): Double {
            val potSize = if (settings.reinvestProfits) cashAfter + invested else settings.budget
            val limit = if (settings.reinvestProfits) cashAfter else minOf(cashAfter, settings.budget - invested)
            return minOf(potSize / slots, limit)
        }

        private fun sharesFor(v: MarketView, money: Double = slotMoney()) = floor(money / (v.price * (1 + hs))).toInt()

        /** Grundsätzlich kaufbar mit einem Slot-Anteil des Topfs (unabhängig davon, ob gerade Cash frei ist). */
        fun affordable(v: MarketView): Boolean {
            val potSize = if (settings.reinvestProfits) cashAfter + invested else settings.budget
            val shares = sharesFor(v, potSize / slots)
            if (shares < 1) return false
            val notional = shares * v.price * (1 + hs)
            return Fees.roundTripCostPct(notional, settings.subscription, hs) <= maxCost
        }

        fun sell(pos: Position, price: Double, reason: String): Decision.Sell {
            val notional = pos.shares * price * (1 - hs)
            cashAfter += notional - Fees.orderFee(notional, settings.subscription)
            invested -= pos.shares * pos.entryPrice
            held -= pos.isin
            return Decision.Sell(pos.isin, pos.shares, price, reason)
        }

        fun tryBuy(v: MarketView, stopPct: Double, reason: String, notes: MutableList<String>): Decision.Buy? {
            val name = v.instrument.name
            val buyPrice = v.price * (1 + hs)
            val shares = sharesFor(v)
            if (shares < 1) {
                notes += "$name: Signal, aber ein Anteil (${eur(buyPrice)}) passt nicht in den Topf."
                return null
            }
            val notional = shares * buyPrice
            val cost = Fees.roundTripCostPct(notional, settings.subscription, hs)
            if (cost > maxCost) {
                notes += "$name: Signal, aber Kosten ${pct(cost)} für ${eur(notional)} zu hoch."
                return null
            }
            cashAfter -= notional + Fees.orderFee(notional, settings.subscription)
            invested += notional
            held += v.instrument.isin
            return Decision.Buy(v.instrument.isin, shares, v.price, v.price * (1 - stopPct), reason)
        }
    }

    private fun trendOk(v: MarketView, p: StrategyParams): Boolean {
        val trend = Indicators.sma(v.weeklyCloses, p.trendWeeks) ?: return false
        return v.price > trend
    }

    /** Tagesschlusskurse, der letzte (heutige) durch den aktuellen Preis ersetzt. */
    private fun closesWithPrice(view: MarketView): List<Double> =
        if (view.daily.isEmpty()) listOf(view.price)
        else view.daily.dropLast(1).map { it.close } + view.price

    private fun eur(v: Double) = "%.2f €".format(v)
    private fun pct(v: Double) = "%.1f %%".format(v * 100)
}
