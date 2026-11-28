package app.handelsbot.engine

import java.io.File
import java.time.LocalDate

/**
 * Rückblick-Test: ./gradlew :engine:run            (Standardbericht)
 *                 ./gradlew :engine:run --args=grid  (zusätzlich Robustheitsprüfung)
 * Erwartet data/<ISIN>.csv aus tools/fetch_history.py.
 */
fun main(args: Array<String>) {
    val dataDir = File("data")
    val instruments = Universe.default.associateBy { it.isin }
    val bars = instruments.keys.associateWith { isin -> loadCsv(File(dataDir, "$isin.csv")) }
    val base = Settings()
    val dip = base.copy(strategy = base.strategy.copy(kind = StrategyKind.DIP))
    val rot = base.copy(strategy = base.strategy.copy(kind = StrategyKind.ROTATION))

    fun run(s: Settings, fill: Backtest.Fill = Backtest.Fill.CLOSE, from: LocalDate? = null, to: LocalDate? = null,
            only: Map<String, Instrument> = instruments) =
        Backtest(only, bars.filterKeys { it in only }, s, fill).run(from, to)

    fun hold(r: Backtest.Result, s: Settings) = Backtest.buyAndHold(
        bars.getValue(Universe.BENCHMARK), s.budget, s.subscription, s.costs.halfSpreadPct, r.start, r.end)

    println("═══ Handelsbot · Rückblick-Test (Simulation, keine echten Orders) ═══")
    println("Budget ${eur(base.budget)} · PRIME+ · ${Strategy.slotCount(base)} Position(en) · Gewinne bleiben im Topf")
    println("Annahmen: ganze Anteile, halber Spread ${pct(base.costs.halfSpreadPct)} je Seite, Gebühren nach Abo, keine Steuern\n")

    println("Welche ETFs passen bei ${eur(base.budget)} ins Budget (Kurs heute)?")
    val affordableToday = instruments.filterKeys { isin ->
        val price = bars.getValue(isin).last().close * (1 + base.costs.halfSpreadPct)
        val shares = (base.budget / Strategy.slotCount(base) / price).toInt()
        val ok = shares >= 1 && Fees.roundTripCostPct(shares * price, base.subscription, base.costs.halfSpreadPct) <=
            base.costs.maxRoundTripCostPct
        println("  %-26s %s".format(instruments.getValue(isin).name, when {
            shares < 1 -> "zu teuer (1 Anteil ${eur(price)})"
            !ok -> "nur $shares Anteil(e) = ${eur(shares * price)} → unter 250 €, Gebühr zu hoch"
            else -> "ok: $shares Anteile = ${eur(shares * price)}"
        }))
        ok
    }

    val dipFull = run(dip)
    val rotFull = run(rot)
    val start = maxOf(dipFull.start, rotFull.start)
    println("\n── Gesamtzeitraum ab $start (${"%.1f".format(rotFull.years)} Jahre) ──")
    println(summaryHeader())
    println(summaryRow("Einfach halten: MSCI World", hold(rotFull, base)))
    println(summaryRow("Rücksetzer (DIP), Ausführung abends", dipFull))
    println(summaryRow("Rücksetzer (DIP), Ausführung morgens", run(dip, Backtest.Fill.NEXT_OPEN)))
    println(summaryRow("Rotation, Ausführung abends", rotFull))
    println(summaryRow("Rotation, Ausführung morgens", run(rot, Backtest.Fill.NEXT_OPEN)))
    println(summaryRow("Rotation, nur heute bezahlbare (${affordableToday.size})", run(rot, only = affordableToday)))
    val rotNoHalt = rot.copy(strategy = rot.strategy.copy(haltDrawdownPct = 1.0))
    println(summaryRow("Rotation ohne Verlust-Stopp", run(rotNoHalt)))
    listOf("DIP" to dipFull, "Rotation" to rotFull).forEach { (n, r) ->
        r.haltedOn?.let { println("  ⚠ $n: Verlust-Stopp (−15 % vom Budget) ausgelöst am $it, danach keine Käufe mehr") }
    }

    println("\n── Jahr für Jahr (jedes Jahr frisch mit ${eur(base.budget)}) ──")
    println("  Jahr   Halten     DIP        Rotation   Rot.-Trades")
    for (year in rotFull.start.year..rotFull.end.year) {
        val from = maxOf(LocalDate.of(year, 1, 1), rotFull.start)
        val to = minOf(LocalDate.of(year, 12, 31), rotFull.end)
        val d = run(dip, from = from, to = to)
        val r = run(rotNoHalt, from = from, to = to)
        println("  %d   %8s   %8s   %8s   %3d".format(year, pct(hold(r, base).totalReturn), pct(d.totalReturn),
            pct(r.totalReturn), r.trades.size))
    }

    println("\n── Rotation: Budget und Abo ──")
    println(summaryHeader())
    for (budget in listOf(300.0, 600.0, 1000.0, 2500.0)) for (sub in Subscription.entries) {
        val s = rotNoHalt.copy(budget = budget, subscription = sub)
        println(summaryRow("${eur(budget)} ${if (sub == Subscription.FREE) "FREE" else "PRIME+"} (${Strategy.slotCount(s)} Pos.)", run(s)))
    }

    println("\n── Rotation: Ausstiegsgründe ──")
    rotFull.trades.groupBy { it.reason.substringBefore(":") }.forEach { (reason, list) ->
        println("  %-24s %3d Trades, Ø %s".format(reason, list.size, pct(list.map { it.pnlPct }.average())))
    }
    println("\n── Rotation: letzte 10 Trades ──")
    for (t in rotFull.trades.takeLast(10)) {
        println("  %s → %s  %-24s %3d × %8s → %8s  %7s  %s".format(t.entryDate, t.exitDate,
            instruments.getValue(t.isin).name, t.shares, eur(t.entryPrice), eur(t.exitPrice), pct(t.pnlPct), t.reason))
    }

    if ("grid" in args) {
        println("\n── Robustheit Rotation (nicht zum Aussuchen des Besten!) ──")
        println("  Stärke  Abstand  Trend  " + summaryHeader().substringAfter("  ").trimStart())
        for (mw in listOf(13, 26, 39)) for (margin in listOf(0.0, 0.05, 0.10)) for (tw in listOf(30, 40, 50)) {
            val s = rotNoHalt.copy(strategy = rotNoHalt.strategy.copy(momentumWeeks = mw, switchMarginPct = margin, trendWeeks = tw))
            println("  %3d W.  %6s  %3d W.  %s".format(mw, pct(margin), tw, summaryRow("", run(s)).trimStart()))
        }
    }
}

private fun summaryHeader() =
    "  %-40s %10s  %8s  %7s  %8s  %6s  %7s  %7s  %9s".format(
        "", "Endwert", "Rendite", "p. a.", "max. DD", "Trades", "Treffer", "Gebühr", "investiert")

private fun summaryRow(label: String, r: Backtest.Result) =
    "  %-40s %10s  %8s  %7s  %8s  %6d  %7s  %7s  %9s".format(
        label, eur(r.finalEquity), pct(r.totalReturn), pct(r.cagr), pct(r.maxDrawdown),
        r.trades.size, pct(r.winRate), eur(r.feesPaid), pct(r.exposure))

private fun eur(v: Double) = "%.2f €".format(v)
private fun pct(v: Double) = "%.1f %%".format(v * 100)

private fun loadCsv(file: File): List<Bar> = file.readLines().drop(1).map { line ->
    val c = line.split(',')
    Bar(LocalDate.parse(c[0]), c[1].toDouble(), c[2].toDouble(), c[3].toDouble(), c[4].toDouble())
}
