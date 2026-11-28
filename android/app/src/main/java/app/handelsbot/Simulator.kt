package app.handelsbot

import android.content.Context
import app.handelsbot.engine.Bar
import app.handelsbot.engine.Decision
import app.handelsbot.engine.Fees
import app.handelsbot.engine.Instrument
import app.handelsbot.engine.MarketView
import app.handelsbot.engine.Position
import app.handelsbot.engine.Strategy
import app.handelsbot.engine.StrategyKind
import app.handelsbot.engine.Universe
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Papierhandel: echte Kurse und Kostenvorschauen von Scalable, aber nur ein virtuelles Depot.
 * Es wird nie eine Order abgeschickt (kein --confirm, Sitzung nur lesend).
 */
class Simulator(private val context: Context) {
    private val store = Store.get(context)
    private val market = Market(ScCli(context))
    private val names = Universe.default.associate { it.isin to it.name }

    /** Ergebnis eines Laufs für Anzeige und Protokoll. */
    data class Outcome(val summary: String, val trades: List<TradeRecord>)

    suspend fun check(forceRebalance: Boolean = false): Outcome = lock.withLock {
        try {
            run(forceRebalance)
        } catch (e: CliException) {
            store.update { it.copy(lastError = "${e.code}: ${e.message}", lastCheck = Instant.now()) }
            if (e.needsLogin) Notifier.login(context, "Bitte in der App neu anmelden (${e.code}).")
            Outcome("Fehler: ${e.message}", emptyList())
        } catch (e: Exception) {
            store.update { it.copy(lastError = e.toString().take(300), lastCheck = Instant.now()) }
            Outcome("Fehler: $e", emptyList())
        }
    }

    private suspend fun run(forceRebalance: Boolean): Outcome {
        val settings = store.settings.value.toEngine()
        var state = store.state.value
        val today = LocalDate.now(ZONE)
        val now = Instant.now()
        val notes = mutableListOf<String>()
        val newTrades = mutableListOf<TradeRecord>()
        val hs = settings.costs.halfSpreadPct

        // Rotation entscheidet freitags (oder auf Knopfdruck), Rücksetzer jeden Handelstag
        val decisionDay = forceRebalance || settings.strategy.kind == StrategyKind.DIP ||
            today.dayOfWeek == DayOfWeek.FRIDAY
        val held = state.positions.map { it.isin }
        val toQuote = (if (decisionDay) Universe.default.map { it.isin } else held) + Universe.BENCHMARK

        val quotes = toQuote.distinct().associateWith { market.quote(it) }
        val bench = quotes.getValue(Universe.BENCHMARK)
        if (bench.outdated && !forceRebalance) {
            store.update { it.copy(lastCheck = now, lastNotes = listOf("Heute kein Handel (Kurse veraltet). Nichts getan."), lastError = null) }
            return Outcome("Kein Handelstag", emptyList())
        }
        if (state.benchmarkStart == null) state = state.copy(benchmarkStart = bench.mid)

        // 1) Stop-Loss simulieren: Stundenkerzen seit der letzten Prüfung bzw. seit dem Kauf
        var cash = state.cash
        val positions = state.positions.toMutableList()
        for (pos in positions.toList()) {
            val since = maxOf(state.lastCheck ?: Instant.EPOCH, pos.entryDate.atStartOfDay(ZONE).toInstant())
            val hit = market.candles(pos.isin, "one_week").firstOrNull { it.end > since && it.low <= pos.stopPrice }
                ?: continue
            val price = minOf(pos.stopPrice, hit.open) * (1 - hs) // bei Kurslücke schlechterer Kurs
            val trade = sellRecord(pos, price, settings.subscription, "Stop-Loss beim Broker (simuliert, ${hit.start.atZone(ZONE).toLocalDate()})")
            cash += pos.shares * price - trade.fee
            positions -= pos
            newTrades += trade
        }

        // 2) Handelstage zählen (einmal pro Kalendertag)
        val newDay = state.lastCheck?.atZone(ZONE)?.toLocalDate() != today
        if (newDay) positions.replaceAll { it.copy(heldDays = it.heldDays + 1) }

        // 3) Entscheidung
        if (decisionDay) {
            val views = Universe.default.mapNotNull { inst -> view(inst, quotes.getValue(inst.isin), now) }
            val halted = state.halted
            val report = Strategy.decide(views, positions.toList(), cash, settings, halted, forceRebalance)
            notes += report.notes
            if (forceRebalance) notes += "Wochenprüfung per Knopf ausgelöst."

            for (d in report.decisions.filterIsInstance<Decision.Sell>()) {
                val pos = positions.find { it.isin == d.isin } ?: continue
                val price = quotes.getValue(d.isin).bid
                val trade = sellRecord(pos, price, settings.subscription, d.reason)
                cash += pos.shares * price - trade.fee
                positions -= pos
                newTrades += trade
            }
            for (d in report.decisions.filterIsInstance<Decision.Buy>()) {
                val ask = quotes.getValue(d.isin).ask
                var shares = d.shares
                while (shares > 0 && shares * ask + Fees.orderFee(shares * ask, settings.subscription) > cash) shares--
                if (shares < 1) { notes += "${names[d.isin]}: Geld reicht zum Briefkurs nicht."; continue }
                val volume = shares * ask
                val fee = Fees.orderFee(volume, settings.subscription)
                // Echte Kostenangabe von Scalable holen (nur Vorschau, wird nie abgeschickt)
                val preview = runCatching { market.buyPreview(d.isin, volume + ask * 0.5) }
                    .onFailure { notes += "${names[d.isin]}: Kostenvorschau nicht verfügbar (${it.message?.take(80)})." }
                    .getOrNull()
                if (preview?.shares != null && preview.shares != shares) {
                    notes += "${names[d.isin]}: Scalable-Vorschau rechnet mit ${preview.shares} statt $shares Anteilen."
                }
                cash -= volume + fee
                positions += Position(d.isin, shares, ask, today, ask * (d.stopPrice / d.price))
                newTrades += TradeRecord(now, true, d.isin, names[d.isin] ?: d.isin, shares, ask, fee, d.reason,
                    scalableCost = preview?.entryCost)
            }
        } else {
            notes += "Rotation entscheidet freitags. Heute: Stop-Loss geprüft und Wert erfasst."
        }

        // 4) Bewerten (Geldkurs = was man beim Verkauf bekäme)
        val prices = state.lastPrices + quotes.mapValues { it.value.bid }
        val equity = cash + positions.sumOf { it.shares * (prices[it.isin] ?: it.entryPrice) }
        val history = state.history.filter { it.date != today } + DayValue(today, equity, bench.mid)

        var halted = state.halted
        val haltLimit = state.haltBase * (1 - store.settings.value.haltPct)
        if (!halted && store.settings.value.haltPct < 1.0 && equity < haltLimit) {
            halted = true
            notes += "Verlust-Stopp: Wert unter %.2f €. Keine neuen Käufe, bis du ihn in der App aufhebst.".format(haltLimit)
            Notifier.trade(context, "Verlust-Stopp ausgelöst", "Simulierter Topf: %.2f €".format(equity))
        }

        store.saveState(state.copy(
            cash = cash, positions = positions, trades = state.trades + newTrades, history = history,
            halted = halted, lastCheck = now, lastNotes = notes, lastError = null, lastPrices = prices,
        ))
        for (t in newTrades) {
            Notifier.trade(context,
                "Simulation: ${if (t.buy) "Kauf" else "Verkauf"} ${t.name}",
                "%d × %.2f € · %s".format(t.shares, t.price, t.reason))
        }
        return Outcome(if (newTrades.isEmpty()) "Keine Änderung" else "${newTrades.size} simulierte Order(s)", newTrades)
    }

    private fun sellRecord(pos: Position, price: Double, sub: app.handelsbot.engine.Subscription, reason: String): TradeRecord {
        val fee = Fees.orderFee(pos.shares * price, sub)
        return TradeRecord(Instant.now(), false, pos.isin, names[pos.isin] ?: pos.isin, pos.shares, price, fee, reason,
            pnl = pos.shares * (price - pos.entryPrice) - fee)
    }

    /** Baut aus CLI-Daten dieselbe Sicht, die der Rückblick-Test der Strategie gibt. */
    private suspend fun view(inst: Instrument, quote: Quote, now: Instant): MarketView? {
        val daily = market.candles(inst.isin, "one_month").map { c ->
            Bar(c.start.atZone(ZONE).toLocalDate(), c.open, c.high, c.low, c.close)
        }
        // Abgeschlossene Wochenkerzen + aktueller Kurs als laufende Woche
        val weekly = market.candles(inst.isin, "one_year").filter { it.end <= now }.map { it.close } + quote.mid
        if (daily.isEmpty()) return null
        return MarketView(inst, daily, weekly.takeLast(52), quote.mid)
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Berlin")
        private val lock = Mutex()
    }
}
