package app.handelsbot

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Fehler der CLI, mit Kennung (z. B. no_session) für die Anzeige und die Anmelde-Erinnerung. */
class CliException(val code: String, message: String) : Exception(message) {
    val needsLogin get() = code.contains("session") || code.contains("auth") || code.contains("login") ||
        code.contains("token") || code.contains("mfa")
}

data class Quote(
    val bid: Double,
    val ask: Double,
    val mid: Double,
    val outdated: Boolean,
    val time: Instant,
)

data class Candle(
    val start: Instant,
    val end: Instant,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
)

/** Kostenvorschau von Scalable für einen (nicht abgeschickten) Kauf. */
data class CostPreview(
    val shares: Int?,
    val volume: Double?,
    val entryCost: Double?,
    val raw: String,
)

/** Nur lesende Marktabfragen über die eingebaute Scalable-CLI. */
class Market(private val sc: ScCli) {

    private suspend fun data(vararg args: String): JSONObject {
        val result = sc.run(*args, "--json", timeoutSeconds = 90)
        val text = result.stdout.trim()
        val json = runCatching { JSONObject(text) }.getOrNull()
            ?: throw CliException("cli_output", "Unerwartete Ausgabe (Exit ${result.exitCode}): ${(text + result.stderr).take(300)}")
        if (!json.optBoolean("ok")) {
            val err = json.optJSONObject("error")
            throw CliException(err?.optString("code") ?: "unknown", err?.optString("message") ?: text.take(300))
        }
        return json.getJSONObject("data")
    }

    suspend fun quote(isin: String): Quote {
        val r = data("broker", "quote", "--isin", isin).getJSONObject("result")
        return Quote(
            bid = r.getDouble("quote_bid_price"),
            ask = r.getDouble("quote_ask_price"),
            mid = r.getDouble("quote_mid_price"),
            outdated = r.optBoolean("quote_is_outdated", false),
            time = Instant.parse(r.getString("quote_timestamp_utc")),
        )
    }

    /** timeframe: intraday (10 min), one_week (1 h), one_month (1 Tag), one_year (1 Woche), max (1 Monat). */
    suspend fun candles(isin: String, timeframe: String): List<Candle> {
        val list = data("broker", "candlesticks", "--isin", isin, "--timeframe", timeframe).getJSONArray("candlesticks")
        return (0 until list.length()).map { i ->
            val c = list.getJSONObject(i)
            Candle(
                start = Instant.parse(c.getString("start_time_utc")),
                end = Instant.parse(c.getString("end_time_utc")),
                open = c.getString("open").toDouble(),
                high = c.getString("high").toDouble(),
                low = c.getString("low").toDouble(),
                close = c.getString("close").toDouble(),
            )
        }.sortedBy { it.start }
    }

    /**
     * Phase-1-Vorschau eines Kaufs: liefert Scalables echte Kostenangabe.
     * Es wird NIE --confirm gesendet, die Sitzung ist zudem nur lesend: es entsteht keine Order.
     */
    suspend fun buyPreview(isin: String, amount: Double): CostPreview {
        val d = data("broker", "trade", "buy", "--isin", isin, "--amount", "%.2f".format(java.util.Locale.ROOT, amount), "--venue", "eix")
        val calc = find(d, "calculation") as? JSONObject
        val costs = find(d, "ex_ante_costs") as? JSONObject
        val entry = costs?.optJSONObject("entryCosts")?.optJSONObject("total")?.optDouble("amount")?.takeUnless { it.isNaN() }
        return CostPreview(
            shares = calc?.optString("shares")?.toIntOrNull(),
            volume = calc?.optString("estimated_order_volume")?.toDoubleOrNull(),
            entryCost = entry,
            raw = costs?.toString()?.take(2_000) ?: "",
        )
    }

    suspend fun whoami(): JSONObject = data("whoami")

    private fun find(node: Any?, key: String): Any? = when (node) {
        is JSONObject -> if (node.has(key)) node.get(key) else node.keys().asSequence().firstNotNullOfOrNull { find(node.get(it), key) }
        is JSONArray -> (0 until node.length()).firstNotNullOfOrNull { find(node.get(it), key) }
        else -> null
    }
}
