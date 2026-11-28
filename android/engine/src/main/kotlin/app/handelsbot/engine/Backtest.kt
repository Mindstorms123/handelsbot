package app.handelsbot.engine

import java.time.LocalDate
import java.time.temporal.IsoFields
import kotlin.math.floor

/**
 * Spielt die Strategie Tag für Tag auf historischen Tageskursen durch.
 *
 * Der Strategie werden nur so viele Daten gegeben, wie die Scalable-CLI in der App liefert
 * (25 Tageskerzen, 52 Wochenschlusskurse), damit der Test nicht mehr „weiß“ als der Bot.
 */
class Backtest(
    private val instruments: Map<String, Instrument>,
    private val bars: Map<String, List<Bar>>,
    private val settings: Settings,
    private val fill: Fill = Fill.CLOSE,
) {
    /** CLOSE: Entscheidung und Ausführung kurz vor Handelsschluss. NEXT_OPEN: Ausführung erst am nächsten Morgen (vorsichtiger). */
    enum class Fill { CLOSE, NEXT_OPEN }

    data class Trade(
        val isin: String,
        val shares: Int,
        val entryDate: LocalDate,
        val entryPrice: Double,
        val exitDate: LocalDate,
        val exitPrice: Double,
        val fees: Double,
        val reason: String,
    ) {
        val pnl get() = shares * (exitPrice - entryPrice) - fees
        val pnlPct get() = pnl / (shares * entryPrice)
    }

    data class Result(
        val start: LocalDate,
        val end: LocalDate,
        val budget: Double,
        val equity: List<Pair<LocalDate, Double>>,
        val trades: List<Trade>,
        val feesPaid: Double,
        val daysInvested: Int,
        val haltedOn: LocalDate?,
    ) {
        val finalEquity get() = equity.last().second
        val totalReturn get() = finalEquity / budget - 1
        val years get() = (end.toEpochDay() - start.toEpochDay()) / 365.25
        val cagr get() = Math.pow(finalEquity / budget, 1 / years) - 1
        val maxDrawdown: Double
            get() {
                var peak = Double.MIN_VALUE; var dd = 0.0
                for ((_, e) in equity) { peak = maxOf(peak, e); dd = minOf(dd, e / peak - 1) }
                return dd
            }
        val winRate get() = if (trades.isEmpty()) 0.0 else trades.count { it.pnl > 0 }.toDouble() / trades.size
        val exposure get() = daysInvested.toDouble() / equity.size
    }

    private data class Pending(val decision: Decision)

    fun run(from: LocalDate? = null, to: LocalDate? = null): Result {
        val hs = settings.costs.halfSpreadPct
        val sub = settings.subscription
        val byDate = bars.mapValues { (_, list) -> list.associateBy { it.date } }
        val allDates = bars.values.flatten().map { it.date }.distinct().sorted()
            .filter { (from == null || it >= from) && (to == null || it <= to) }

        var cash = settings.budget
        val positions = mutableListOf<Position>()
        val openEntryFees = mutableMapOf<String, Double>()
        val trades = mutableListOf<Trade>()
        val equity = mutableListOf<Pair<LocalDate, Double>>()
        var fees = 0.0
        var daysInvested = 0
        var halted: LocalDate? = null
        var pending = listOf<Pending>()
        var started = false

        fun sell(pos: Position, date: LocalDate, rawPrice: Double, reason: String) {
            val price = rawPrice * (1 - hs)
            val notional = pos.shares * price
            val fee = Fees.orderFee(notional, sub)
            cash += notional - fee
            fees += fee
            trades += Trade(pos.isin, pos.shares, pos.entryDate, pos.entryPrice, date, price,
                fee + (openEntryFees.remove(pos.isin) ?: 0.0), reason)
            positions.remove(pos)
        }

        fun buy(d: Decision.Buy, date: LocalDate, rawPrice: Double) {
            val price = rawPrice * (1 + hs)
            val notional = d.shares * price
            val fee = Fees.orderFee(notional, sub)
            if (notional + fee > cash + 1e-9) return // Geld reicht doch nicht (z. B. Kurslücke)
            cash -= notional + fee
            fees += fee
            openEntryFees[d.isin] = fee
            // Stop-Loss wird nach der Ausführung relativ zum tatsächlichen Kurs beim Broker gesetzt
            positions += Position(d.isin, d.shares, price, date, rawPrice * (d.stopPrice / d.price))
        }

        for (date in allDates) {
            // Ausstehende Orders vom Vortag zur Eröffnung ausführen (nur Fill.NEXT_OPEN)
            for (p in pending) {
                val bar = byDate[p.decision.isin]?.get(date) ?: continue
                when (val d = p.decision) {
                    is Decision.Sell -> positions.find { it.isin == d.isin }?.let { sell(it, date, bar.open, d.reason) }
                    is Decision.Buy -> buy(d, date, bar.open)
                }
            }
            pending = emptyList()

            // Stop-Loss beim Broker: greift während des Tages
            for (pos in positions.toList()) {
                val bar = byDate[pos.isin]?.get(date) ?: continue
                when {
                    bar.open <= pos.stopPrice -> sell(pos, date, bar.open, "Stop-Loss (Kurslücke)")
                    bar.low <= pos.stopPrice -> sell(pos, date, pos.stopPrice, "Stop-Loss")
                }
            }
            positions.replaceAll { pos ->
                if (byDate[pos.isin]?.containsKey(date) == true) pos.copy(heldDays = pos.heldDays + 1) else pos
            }

            val views = instruments.values.mapNotNull { inst -> viewFor(inst, date) }
            // Die Wertkurve beginnt, sobald der erste ETF genug Vorlauf hat (40 Wochen)
            if (!started) {
                if (views.isEmpty()) continue
                started = true
            }

            val value = cash + positions.sumOf { pos ->
                pos.shares * (byDate[pos.isin]?.get(date)?.close ?: lastClose(pos.isin, date))
            }
            equity += date to value
            if (positions.isNotEmpty()) daysInvested++
            if (halted == null && value < settings.budget * (1 - settings.strategy.haltDrawdownPct)) halted = date

            val report = Strategy.decide(views, positions.toList(), cash, settings, halted != null)
            when (fill) {
                Fill.CLOSE -> for (d in report.decisions) {
                    val close = byDate[d.isin]!![date]!!.close
                    when (d) {
                        is Decision.Sell -> positions.find { it.isin == d.isin }?.let { sell(it, date, close, d.reason) }
                        is Decision.Buy -> buy(d, date, close)
                    }
                }
                Fill.NEXT_OPEN -> pending = report.decisions.map { Pending(it) }
            }
        }

        // Offene Positionen am Ende zum letzten Schlusskurs bewerten (nicht verkaufen)
        return Result(equity.first().first, equity.last().first, settings.budget, equity, trades, fees, daysInvested, halted)
    }

    private val weeklyCache = mutableMapOf<String, List<Pair<LocalDate, Double>>>()

    /** Wochenschlusskurse (letzter Handelstag je Kalenderwoche). */
    private fun weekly(isin: String) = weeklyCache.getOrPut(isin) {
        bars[isin]!!.groupBy { it.date.get(IsoFields.WEEK_BASED_YEAR) * 100 + it.date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
            .values.map { week -> week.last().date to week.last().close }
            .sortedBy { it.first }
    }

    private fun viewFor(inst: Instrument, date: LocalDate): MarketView? {
        val list = bars[inst.isin] ?: return null
        val idx = list.binarySearchBy(date) { it.date }
        if (idx < 0) return null // an diesem Tag kein Handel für diesen ETF
        val daily = list.subList(maxOf(0, idx - 24), idx + 1)
        if (daily.size < 25) return null
        // Abgeschlossene Wochen plus die laufende Woche mit dem heutigen Schluss (wie die CLI-Wochenkerzen)
        val completed = weekly(inst.isin)
            .filter { it.first < date && !sameIsoWeek(it.first, date) }
            .map { it.second }
        val weeklyCloses = (completed + list[idx].close).takeLast(52)
        if (weeklyCloses.size < settings.strategy.trendWeeks) return null
        return MarketView(inst, daily, weeklyCloses, list[idx].close)
    }

    private fun sameIsoWeek(a: LocalDate, b: LocalDate) =
        a.get(IsoFields.WEEK_BASED_YEAR) == b.get(IsoFields.WEEK_BASED_YEAR) &&
            a.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) == b.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

    private fun lastClose(isin: String, date: LocalDate): Double =
        bars[isin]!!.last { it.date <= date }.close

    companion object {
        /** Vergleich: am ersten Tag so viele ganze Anteile wie möglich kaufen und liegen lassen. */
        fun buyAndHold(bars: List<Bar>, budget: Double, sub: Subscription, halfSpreadPct: Double,
                       from: LocalDate, to: LocalDate): Result {
            val period = bars.filter { it.date in from..to }
            val price = period.first().close * (1 + halfSpreadPct)
            val shares = floor(budget / price).toInt()
            val fee = Fees.orderFee(shares * price, sub)
            val rest = budget - shares * price - fee
            val equity = period.map { it.date to rest + shares * it.close }
            return Result(period.first().date, period.last().date, budget, equity, emptyList(), fee, equity.size, null)
        }
    }
}
