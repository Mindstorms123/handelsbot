package app.handelsbot.engine

import java.time.LocalDate

/** Eine Tageskerze in EUR. */
data class Bar(
    val date: LocalDate,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
)

data class Instrument(val isin: String, val name: String)

enum class Subscription { FREE, PRIME_PLUS }

/** Alles, was der Nutzer in der App einstellt. */
data class Settings(
    /** Höchstbetrag, den der Bot insgesamt investieren darf (EUR). */
    val budget: Double = 300.0,
    val subscription: Subscription = Subscription.PRIME_PLUS,
    /** Höchstens so viele Positionen gleichzeitig (wird zusätzlich durch das Budget begrenzt). */
    val maxPositions: Int = 3,
    /**
     * true: Gewinne bleiben im Topf und werden mit angelegt (der Topf wächst/schrumpft).
     * false: der Bot legt nie mehr als `budget` an, Gewinne bleiben als Cash liegen.
     * In beiden Fällen nutzt der Bot nur seinen eigenen Topf, nie den Rest des Depots.
     */
    val reinvestProfits: Boolean = true,
    val strategy: StrategyParams = StrategyParams(),
    val costs: CostParams = CostParams(),
)

enum class StrategyKind {
    /** Kurze Rücksetzer im Aufwärtstrend kaufen, nach Erholung verkaufen (Tage). */
    DIP,
    /** Immer den ETF mit dem stärksten Trend halten, wöchentlich prüfen (Wochen bis Monate). */
    ROTATION,
}

/** Regeln der Strategie. Standardwerte sind bewusst gängige Lehrbuchwerte, nicht optimiert. */
data class StrategyParams(
    val kind: StrategyKind = StrategyKind.DIP,
    /** Trendfilter: Kurs muss über dem Durchschnitt der letzten n Wochenschlusskurse liegen (≈ 200 Tage). */
    val trendWeeks: Int = 40,
    /** Rücksetzer: RSI über rsiPeriod Tage muss unter entryRsi liegen. */
    val rsiPeriod: Int = 2,
    val entryRsi: Double = 10.0,
    /** Ausstieg, sobald der Schlusskurs über dem Durchschnitt der letzten exitSmaDays Tage liegt. */
    val exitSmaDays: Int = 5,
    /** Spätestens nach so vielen Handelstagen verkaufen. */
    val maxHoldDays: Int = 10,
    /** Stop-Loss beim Broker, prozentual unter dem Einstiegskurs. */
    val stopLossPct: Double = 0.07,
    /** Rotation: Stärke = Kursentwicklung der letzten n Wochen. */
    val momentumWeeks: Int = 26,
    /** Rotation: nur wechseln, wenn der neue ETF mindestens so viele Prozentpunkte stärker ist (spart Hin und Her). */
    val switchMarginPct: Double = 0.05,
    /** Rotation: weiter Stop-Loss beim Broker nur gegen Crashs. */
    val rotationStopLossPct: Double = 0.15,
    /** Verlust-Stopp für den ganzen Bot: fällt das Vermögen so weit unter das Budget, wird nicht mehr gekauft. */
    val haltDrawdownPct: Double = 0.15,
)

data class CostParams(
    /** Halber Spread pro Seite (0.001 = 0,1 %). */
    val halfSpreadPct: Double = 0.001,
    /**
     * Höchstens zulässige Kosten für Kauf + Verkauf zusammen, relativ zum Orderwert.
     * DIP hält nur Tage und verdient pro Trade wenig → streng. Rotation hält Wochen bis Monate →
     * 2 × 0,99 € sind vertretbar, sonst säße ein Topf unter 250 € dauerhaft in Cash fest.
     */
    val maxRoundTripCostPct: Double = 0.006,
    val rotationMaxRoundTripCostPct: Double = 0.015,
)

data class Position(
    val isin: String,
    val shares: Int,
    val entryPrice: Double,
    val entryDate: LocalDate,
    val stopPrice: Double,
    val heldDays: Int = 0,
)

/** Die Daten, die der Bot an einem Prüfzeitpunkt pro ETF hat. Entspricht dem, was die CLI liefert. */
data class MarketView(
    val instrument: Instrument,
    /** Letzte Tageskerzen, älteste zuerst. Die CLI liefert ca. 22 (one_month). */
    val daily: List<Bar>,
    /** Wochenschlusskurse, älteste zuerst. Die CLI liefert 52 (one_year). */
    val weeklyCloses: List<Double>,
    /** Aktueller Preis (in der App: Mittelkurs der Quote). */
    val price: Double,
)

sealed interface Decision {
    val isin: String
    val reason: String

    data class Buy(
        override val isin: String,
        val shares: Int,
        val price: Double,
        val stopPrice: Double,
        override val reason: String,
    ) : Decision

    data class Sell(
        override val isin: String,
        val shares: Int,
        val price: Double,
        override val reason: String,
    ) : Decision
}
