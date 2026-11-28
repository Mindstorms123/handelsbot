package app.handelsbot.engine

/**
 * Ordergebühren bei Scalable auf EIX (Stand Herbst 2026, Vergleichsportale):
 * PRIME+: 0 € ab 250 € Orderwert, darunter 0,99 €. FREE: 0,99 € je Order.
 * In der App werden zusätzlich die echten Kosten aus der Ordervorschau geprüft.
 */
object Fees {
    const val PRIME_FREE_FROM = 250.0
    const val SMALL_ORDER_FEE = 0.99

    fun orderFee(notional: Double, subscription: Subscription): Double = when (subscription) {
        Subscription.PRIME_PLUS -> if (notional >= PRIME_FREE_FROM) 0.0 else SMALL_ORDER_FEE
        Subscription.FREE -> SMALL_ORDER_FEE
    }

    /** Geschätzte Kosten für Kauf und späteren Verkauf (gleicher Wert angenommen) als Anteil des Orderwerts. */
    fun roundTripCostPct(notional: Double, subscription: Subscription, halfSpreadPct: Double): Double =
        (2 * orderFee(notional, subscription)) / notional + 2 * halfSpreadPct
}
