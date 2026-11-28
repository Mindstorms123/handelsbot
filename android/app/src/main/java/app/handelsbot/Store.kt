package app.handelsbot

import android.content.Context
import app.handelsbot.engine.Position
import app.handelsbot.engine.Settings
import app.handelsbot.engine.StrategyKind
import app.handelsbot.engine.Subscription
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** Einstellungen, die der Nutzer in der App ändert. */
data class UserSettings(
    val budget: Double = 600.0,
    val subscription: Subscription = Subscription.PRIME_PLUS,
    val kind: StrategyKind = StrategyKind.ROTATION,
    /** Verlust-Stopp in Prozent vom Budget (0.20 = 20 %). 1.0 = aus. */
    val haltPct: Double = 0.20,
) {
    fun toEngine(): Settings {
        val base = Settings()
        return base.copy(
            budget = budget,
            subscription = subscription,
            strategy = base.strategy.copy(kind = kind, haltDrawdownPct = haltPct),
        )
    }
}

data class TradeRecord(
    val time: Instant,
    val buy: Boolean,
    val isin: String,
    val name: String,
    val shares: Int,
    val price: Double,
    val fee: Double,
    val reason: String,
    /** Scalables eigene Kostenangabe aus der Vorschau (nur Käufe), sonst null. */
    val scalableCost: Double? = null,
    val pnl: Double? = null,
)

data class DayValue(val date: LocalDate, val equity: Double, val benchmark: Double)

/** Das virtuelle Depot der Simulation. */
data class PaperState(
    val startDate: LocalDate,
    val budget: Double,
    val cash: Double,
    val positions: List<Position> = emptyList(),
    val trades: List<TradeRecord> = emptyList(),
    val history: List<DayValue> = emptyList(),
    /** Kurs des MSCI World beim Start (Vergleich „einfach halten“). */
    val benchmarkStart: Double? = null,
    val haltBase: Double = budget,
    val halted: Boolean = false,
    val lastCheck: Instant? = null,
    val lastNotes: List<String> = emptyList(),
    val lastError: String? = null,
    /** Zuletzt bewertete Kurse (Geldkurs) je ISIN, für die Anzeige. */
    val lastPrices: Map<String, Double> = emptyMap(),
) {
    val equity get() = cash + positions.sumOf { it.shares * (lastPrices[it.isin] ?: it.entryPrice) }

    companion object {
        fun fresh(budget: Double) = PaperState(startDate = LocalDate.now(), budget = budget, cash = budget)
    }
}

data class LoginInfo(val loginAt: Instant? = null) {
    /** Scalable verlangt spätestens nach 7 Tagen eine neue Anmeldung. */
    val validUntil get() = loginAt?.plusSeconds(7 * 24 * 3600)
}

/** Speichert alles als JSON im privaten App-Speicher (vom Backup ausgenommen). */
class Store private constructor(dir: File) {
    private val settingsFile = File(dir, "settings.json")
    private val stateFile = File(dir, "paper.json")
    private val loginFile = File(dir, "login.json")

    private val _settings = MutableStateFlow(readSettings())
    private val _state = MutableStateFlow(readState() ?: PaperState.fresh(_settings.value.budget))
    private val _login = MutableStateFlow(readLogin())
    val settings: StateFlow<UserSettings> = _settings
    val state: StateFlow<PaperState> = _state
    val login: StateFlow<LoginInfo> = _login

    @Synchronized fun saveSettings(s: UserSettings) { write(settingsFile, settingsJson(s)); _settings.value = s }
    @Synchronized fun saveState(s: PaperState) { write(stateFile, stateJson(s)); _state.value = s }
    @Synchronized fun saveLogin(l: LoginInfo) {
        write(loginFile, JSONObject().put("loginAt", l.loginAt?.toString())); _login.value = l
    }
    @Synchronized fun update(change: (PaperState) -> PaperState) = saveState(change(_state.value))

    private fun write(file: File, json: JSONObject) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(file)
    }

    // ── Einstellungen ──
    private fun settingsJson(s: UserSettings) = JSONObject()
        .put("budget", s.budget).put("subscription", s.subscription.name)
        .put("kind", s.kind.name).put("haltPct", s.haltPct)

    private fun readSettings(): UserSettings = runCatching {
        val j = JSONObject(settingsFile.readText())
        UserSettings(j.getDouble("budget"), Subscription.valueOf(j.getString("subscription")),
            StrategyKind.valueOf(j.getString("kind")), j.getDouble("haltPct"))
    }.getOrDefault(UserSettings())

    private fun readLogin(): LoginInfo = runCatching {
        LoginInfo(JSONObject(loginFile.readText()).optString("loginAt").takeIf { it.isNotBlank() && it != "null" }?.let(Instant::parse))
    }.getOrDefault(LoginInfo())

    // ── Depot ──
    private fun stateJson(s: PaperState) = JSONObject()
        .put("startDate", s.startDate.toString()).put("budget", s.budget).put("cash", s.cash)
        .put("benchmarkStart", s.benchmarkStart).put("haltBase", s.haltBase).put("halted", s.halted)
        .put("lastCheck", s.lastCheck?.toString()).put("lastError", s.lastError)
        .put("lastNotes", JSONArray(s.lastNotes))
        .put("lastPrices", JSONObject(s.lastPrices as Map<*, *>))
        .put("positions", JSONArray(s.positions.map { p ->
            JSONObject().put("isin", p.isin).put("shares", p.shares).put("entryPrice", p.entryPrice)
                .put("entryDate", p.entryDate.toString()).put("stopPrice", p.stopPrice).put("heldDays", p.heldDays)
        }))
        .put("trades", JSONArray(s.trades.map { t ->
            JSONObject().put("time", t.time.toString()).put("buy", t.buy).put("isin", t.isin).put("name", t.name)
                .put("shares", t.shares).put("price", t.price).put("fee", t.fee).put("reason", t.reason)
                .put("scalableCost", t.scalableCost).put("pnl", t.pnl)
        }))
        .put("history", JSONArray(s.history.map { d ->
            JSONObject().put("date", d.date.toString()).put("equity", d.equity).put("benchmark", d.benchmark)
        }))

    private fun readState(): PaperState? = runCatching {
        val j = JSONObject(stateFile.readText())
        fun JSONObject.optDoubleOrNull(k: String) = if (isNull(k) || !has(k)) null else getDouble(k)
        fun JSONObject.optStringOrNull(k: String) = if (isNull(k) || !has(k)) null else getString(k)
        val prices = j.optJSONObject("lastPrices")
        PaperState(
            startDate = LocalDate.parse(j.getString("startDate")),
            budget = j.getDouble("budget"),
            cash = j.getDouble("cash"),
            positions = j.getJSONArray("positions").objects().map { p ->
                Position(p.getString("isin"), p.getInt("shares"), p.getDouble("entryPrice"),
                    LocalDate.parse(p.getString("entryDate")), p.getDouble("stopPrice"), p.getInt("heldDays"))
            },
            trades = j.getJSONArray("trades").objects().map { t ->
                TradeRecord(Instant.parse(t.getString("time")), t.getBoolean("buy"), t.getString("isin"),
                    t.getString("name"), t.getInt("shares"), t.getDouble("price"), t.getDouble("fee"),
                    t.getString("reason"), t.optDoubleOrNull("scalableCost"), t.optDoubleOrNull("pnl"))
            },
            history = j.getJSONArray("history").objects().map { d ->
                DayValue(LocalDate.parse(d.getString("date")), d.getDouble("equity"), d.getDouble("benchmark"))
            },
            benchmarkStart = j.optDoubleOrNull("benchmarkStart"),
            haltBase = j.getDouble("haltBase"),
            halted = j.getBoolean("halted"),
            lastCheck = j.optStringOrNull("lastCheck")?.let(Instant::parse),
            lastNotes = j.getJSONArray("lastNotes").let { a -> (0 until a.length()).map { a.getString(it) } },
            lastError = j.optStringOrNull("lastError"),
            lastPrices = prices?.keys()?.asSequence()?.associateWith { prices.getDouble(it) } ?: emptyMap(),
        )
    }.getOrNull()

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    companion object {
        @Volatile private var instance: Store? = null
        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext.filesDir).also { instance = it }
        }
    }
}
