package app.handelsbot.engine

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EngineTest {

    @Test fun smaAndRsi() {
        assertEquals(2.0, Indicators.sma(listOf(1.0, 2.0, 3.0), 3))
        assertEquals(null, Indicators.sma(listOf(1.0), 2))
        assertEquals(100.0, Indicators.rsi(listOf(1.0, 2.0, 3.0, 4.0), 2))
        assertEquals(0.0, Indicators.rsi(listOf(4.0, 3.0, 2.0, 1.0), 2))
        val mixed = Indicators.rsi(listOf(10.0, 11.0, 10.5, 9.0, 8.5), 2)!!
        // Von Hand nach Wilder: Ø Gewinn 0,125, Ø Verlust 0,6875 → RSI = 100 − 100/(1 + 0,1818) ≈ 15,38
        assertEquals(15.3846, mixed, 1e-3)
    }

    @Test fun primePlusFeesAndSlots() {
        assertEquals(0.0, Fees.orderFee(250.0, Subscription.PRIME_PLUS))
        assertEquals(0.99, Fees.orderFee(249.99, Subscription.PRIME_PLUS))
        assertEquals(0.99, Fees.orderFee(1000.0, Subscription.FREE))
        assertEquals(1, Strategy.slotCount(Settings(budget = 300.0)))
        assertEquals(2, Strategy.slotCount(Settings(budget = 600.0)))
        assertEquals(3, Strategy.slotCount(Settings(budget = 5000.0)))
        assertEquals(1, Strategy.slotCount(Settings(budget = 100.0)))
    }

    private fun view(isin: String, closes: List<Double>, weeklyTrend: Double = 50.0): MarketView {
        val start = LocalDate.of(2026, 1, 1)
        val daily = closes.mapIndexed { i, c -> Bar(start.plusDays(i.toLong()), c, c, c, c) }
        return MarketView(Instrument(isin, isin), daily, List(52) { weeklyTrend }, closes.last())
    }

    /** Fünf Verlusttage in Folge, endet bei `last`. */
    private fun dip(last: Double) = List(20) { last + 6 } + listOf(last + 4, last + 3, last + 2, last + 1, last)

    @Test fun buysDipInUptrendWithWholeSharesWithinBudget() {
        val report = Strategy.decide(listOf(view("A", dip(130.0))), emptyList(), 300.0, Settings(), halted = false)
        val buy = assertIs<Decision.Buy>(report.decisions.single())
        assertEquals(2, buy.shares) // 2 × 130 € = 260 € → über 250 €, also gebührenfrei
        assertTrue(buy.shares * buy.price <= 300.0)
        assertEquals(130.0 * 0.93, buy.stopPrice, 1e-9)
    }

    @Test fun refusesWhenOrderWouldFallBelowFreeLimit() {
        // 2 Anteile à 123 € = 246 € < 250 € → 0,99 € je Seite → Kostenbremse
        val report = Strategy.decide(listOf(view("A", dip(123.0))), emptyList(), 300.0, Settings(), halted = false)
        assertTrue(report.decisions.isEmpty())
        assertTrue(report.notes.any { "Kosten" in it }, report.notes.toString())
    }

    @Test fun noBuyBelowTrendOrWhenHalted() {
        val belowTrend = view("A", dip(130.0), weeklyTrend = 200.0)
        assertTrue(Strategy.decide(listOf(belowTrend), emptyList(), 300.0, Settings(), false).decisions.isEmpty())
        assertTrue(Strategy.decide(listOf(view("A", dip(130.0))), emptyList(), 300.0, Settings(), true).decisions.isEmpty())
    }

    @Test fun sellsAfterRecoveryOrTimeLimit() {
        val recovered = view("A", List(20) { 100.0 } + listOf(95.0, 96.0, 97.0, 99.0, 104.0))
        val pos = Position("A", 2, 95.0, LocalDate.of(2026, 1, 21), 88.0, heldDays = 3)
        val sell = assertNotNull(Strategy.decide(listOf(recovered), listOf(pos), 0.0, Settings(), false)
            .decisions.filterIsInstance<Decision.Sell>().singleOrNull())
        assertTrue(sell.reason.startsWith("Erholt"))

        val flat = view("A", List(25) { 90.0 })
        val old = pos.copy(heldDays = 10)
        val timed = Strategy.decide(listOf(flat), listOf(old), 0.0, Settings(), false).decisions.single()
        assertTrue(timed.reason.startsWith("Zeitlimit"))
    }
}
