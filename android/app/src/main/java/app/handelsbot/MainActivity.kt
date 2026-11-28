@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.handelsbot

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.handelsbot.engine.Fees
import app.handelsbot.engine.Strategy
import app.handelsbot.engine.StrategyKind
import app.handelsbot.engine.Subscription
import app.handelsbot.engine.Universe
import java.text.NumberFormat
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DE = Locale.GERMANY
private val eurFmt = NumberFormat.getCurrencyInstance(DE)
private fun eur(v: Double) = eurFmt.format(v)
private fun pct(v: Double) = (if (v > 0) "+" else "") + String.format(DE, "%.2f %%", v * 100)
private val dateTime = DateTimeFormatter.ofPattern("dd.MM. HH:mm", DE)
private val dateOnly = DateTimeFormatter.ofPattern("dd.MM.yyyy", DE)
private fun Instant.local() = atZone(Simulator.ZONE)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        SimWorker.schedule(this)
        setContent { HandelsbotTheme { App(openUrl = { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }) } }
    }
}

@Composable
private fun App(openUrl: (String) -> Unit, vm: AppViewModel = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snackbar.showSnackbar(it); vm.message = null } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
                listOf("Übersicht" to Icons.Filled.Home, "Verlauf" to Icons.Filled.DateRange, "Einstellungen" to Icons.Filled.Settings)
                    .forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i },
                            icon = { Icon(icon, contentDescription = label) }, label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.secondaryContainer))
                    }
            }
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            TopBar(vm)
            when (tab) {
                0 -> Overview(vm)
                1 -> History(vm)
                else -> SettingsScreen(vm, openUrl)
            }
        }
    }
}

@Composable
private fun TopBar(vm: AppViewModel) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Handelsbot", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        Box(Modifier.clip(RoundedCornerShape(50)).background(LocalPalette.current.simBadge).padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text("SIMULATION", style = MaterialTheme.typography.labelSmall)
        }
    }
    if (vm.busy != null) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = MaterialTheme.colorScheme.primary)
}

// ───────────────────────────── Übersicht ─────────────────────────────

@Composable
private fun Overview(vm: AppViewModel) {
    val state by vm.store.state.collectAsStateWithLifecycle()
    val settings by vm.store.settings.collectAsStateWithLifecycle()
    val login by vm.store.login.collectAsStateWithLifecycle()
    val pal = LocalPalette.current
    val change = state.equity - state.budget
    val benchNow = state.history.lastOrNull()?.benchmark
    val benchStart = state.benchmarkStart
    val benchChange = if (benchNow != null && benchStart != null) benchNow / benchStart - 1 else null

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Text("Simulierter Topf", style = MaterialTheme.typography.labelMedium, color = pal.muted)
        Text(eur(state.equity), style = MaterialTheme.typography.displaySmall)
        Text("${if (change >= 0) "+" else ""}${eur(change)}  (${pct(change / state.budget)})  seit ${state.startDate.format(dateOnly)}",
            color = if (change >= 0) pal.positive else pal.negative, style = MaterialTheme.typography.bodyMedium)
        benchChange?.let { Text("MSCI World einfach halten: ${pct(it)}", color = pal.muted, style = MaterialTheme.typography.bodyMedium) }

        Spacer(Modifier.height(16.dp))
        EquityChart(state, Modifier.fillMaxWidth().height(160.dp))
        Spacer(Modifier.height(16.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { vm.check(false) }, enabled = vm.busy == null, shape = RoundedCornerShape(50)) { Text("Jetzt prüfen") }
            OutlinedButton(onClick = { vm.check(true) }, enabled = vm.busy == null, shape = RoundedCornerShape(50)) { Text("Wochenprüfung") }
        }
        vm.busy?.let { Text("$it Das dauert bis zu einer Minute.", color = pal.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }

        if (state.halted) Banner("Verlust-Stopp aktiv: keine neuen simulierten Käufe.", "Aufheben") { vm.resumeAfterHalt() }
        if (vm.sessionOk == false) Banner("Nicht bei Scalable angemeldet. Bitte unter Einstellungen anmelden.")
        login.validUntil?.let { until ->
            if (until.isBefore(Instant.now().plusSeconds(30 * 3600)))
                Banner("Anmeldung gilt bis ${until.local().format(dateTime)} Uhr. Bitte rechtzeitig erneuern.")
        }
        state.lastError?.let { Banner("Letzter Fehler: $it") }

        SectionTitle("Positionen")
        if (state.positions.isEmpty()) {
            Text("Keine Positionen, der Topf liegt in Cash.", color = pal.muted, modifier = Modifier.padding(vertical = 8.dp))
        }
        for (p in state.positions) {
            val price = state.lastPrices[p.isin] ?: p.entryPrice
            val r = price / p.entryPrice - 1
            ListRow(vm.names[p.isin] ?: p.isin,
                "${p.shares} Anteile · Einstand ${eur(p.entryPrice)} · Stop ${eur(p.stopPrice)}",
                eur(p.shares * price), pct(r), if (r >= 0) pal.positive else pal.negative)
        }
        ListRow("Cash", "Nicht investiert", eur(state.cash), null, null)

        SectionTitle("Letzte Prüfung")
        Text(state.lastCheck?.local()?.format(dateTime)?.let { "$it Uhr" } ?: "Noch nicht geprüft", style = MaterialTheme.typography.bodyLarge)
        for (n in state.lastNotes) Text("· $n", color = pal.muted, style = MaterialTheme.typography.bodyMedium)
        Text("Automatisch Mo–Fr gegen ${SimWorker.CHECK_TIME} Uhr. " +
            if (settings.kind == StrategyKind.ROTATION) "Entscheidung freitags, sonst nur Stop-Loss und Wert." else "Entscheidung täglich.",
            color = pal.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun EquityChart(state: PaperState, modifier: Modifier) {
    val pal = LocalPalette.current
    val h = state.history
    val bench0 = state.benchmarkStart
    if (h.size < 2 || bench0 == null) {
        Box(modifier.clip(RoundedCornerShape(16.dp)).background(pal.card), contentAlignment = Alignment.Center) {
            Text("Der Verlauf erscheint nach den ersten Handelstagen.", color = pal.muted, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    val bot = h.map { it.equity / state.budget - 1 }
    val bench = h.map { it.benchmark / bench0 - 1 }
    val all = bot + bench + 0.0
    val min = all.min()
    val max = all.max()
    val botColor = if (bot.last() >= 0) pal.positive else pal.negative
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val span = (max - min).takeIf { it > 1e-9 } ?: 1.0
            fun y(v: Double) = (size.height * (1 - (v - min) / span)).toFloat()
            fun x(i: Int) = size.width * i / (h.size - 1).toFloat()
            drawLine(pal.line, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), strokeWidth = 2f)
            fun line(values: List<Double>, color: Color, width: Float) {
                val path = Path().apply { values.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
                drawPath(path, color, style = Stroke(width = width))
            }
            line(bench, pal.muted, 3f)
            line(bot, botColor, 5f)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 6.dp)) {
            Legend(botColor, "Bot ${pct(bot.last())}")
            Legend(pal.muted, "MSCI World ${pct(bench.last())}")
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
    Spacer(Modifier.width(6.dp))
    Text(text, style = MaterialTheme.typography.labelMedium, color = LocalPalette.current.muted)
}

// ───────────────────────────── Verlauf ─────────────────────────────

@Composable
private fun History(vm: AppViewModel) {
    val state by vm.store.state.collectAsStateWithLifecycle()
    val pal = LocalPalette.current
    val trades = state.trades.reversed()
    val realized = state.trades.mapNotNull { it.pnl }.sum()
    val fees = state.trades.sumOf { it.fee }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Text("Simulierte Orders", style = MaterialTheme.typography.labelMedium, color = pal.muted)
            Text("${trades.size} Orders · realisiert ${eur(realized)} · Gebühren ${eur(fees)}", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(8.dp))
            if (trades.isEmpty()) Text("Noch keine simulierten Orders.", color = pal.muted, modifier = Modifier.padding(vertical = 12.dp))
        }
        items(trades) { t ->
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(pal.card), contentAlignment = Alignment.Center) {
                    Text(if (t.buy) "↓" else "↑", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("${if (t.buy) "Kauf" else "Verkauf"} · ${t.name}", style = MaterialTheme.typography.bodyLarge)
                    Text("${t.time.local().format(dateTime)} · ${t.shares} × ${eur(t.price)}", color = pal.muted, style = MaterialTheme.typography.bodyMedium)
                    Text(t.reason, color = pal.muted, style = MaterialTheme.typography.bodyMedium)
                    Text("Gebühr ${eur(t.fee)}" + (t.scalableCost?.let { " · Scalable-Vorschau: ${eur(it)}" } ?: ""),
                        color = pal.muted, style = MaterialTheme.typography.bodyMedium)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text((if (t.buy) "−" else "+") + eur(t.shares * t.price), style = MaterialTheme.typography.bodyLarge)
                    t.pnl?.let { Text(eur(it), color = if (it >= 0) pal.positive else pal.negative, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            HorizontalDivider(color = pal.line)
        }
    }
}

// ─────────────────────────── Einstellungen ───────────────────────────

@Composable
private fun SettingsScreen(vm: AppViewModel, openUrl: (String) -> Unit) {
    val settings by vm.store.settings.collectAsStateWithLifecycle()
    val state by vm.store.state.collectAsStateWithLifecycle()
    val login by vm.store.login.collectAsStateWithLifecycle()
    val pal = LocalPalette.current
    var budgetText by remember(settings.budget) { mutableStateOf("%.0f".format(settings.budget)) }
    var showDiag by rememberSaveable { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        SectionTitle("Simulation")
        OutlinedTextField(
            value = budgetText, onValueChange = { budgetText = it.filter { c -> c.isDigit() }.take(6) },
            label = { Text("Höchstbetrag (€)") }, singleLine = true, shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
            supportingText = {
                val b = budgetText.toDoubleOrNull() ?: 0.0
                val slots = Strategy.slotCount(settings.toEngine().copy(budget = b))
                Text(if (b < Fees.PRIME_FREE_FROM) "Unter 250 € kostet bei PRIME+ jede Order 0,99 €."
                     else "$slots Position(en) gleichzeitig. Gilt nach „Neu starten“ (aktuell ${eur(state.budget)}).")
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                budgetText.toDoubleOrNull()?.takeIf { it >= 50 }?.let { vm.saveSettings(settings.copy(budget = it)) }
            }, shape = RoundedCornerShape(50)) { Text("Betrag speichern") }
            OutlinedButton(onClick = { confirmReset = true }, shape = RoundedCornerShape(50)) { Text("Neu starten") }
        }

        Label("Abo")
        Segmented(listOf("PRIME+" to Subscription.PRIME_PLUS, "FREE" to Subscription.FREE), settings.subscription) {
            vm.saveSettings(settings.copy(subscription = it))
        }
        Label("Strategie")
        Segmented(listOf("Rotation" to StrategyKind.ROTATION, "Rücksetzer" to StrategyKind.DIP), settings.kind) {
            vm.saveSettings(settings.copy(kind = it))
        }
        Text(if (settings.kind == StrategyKind.ROTATION)
            "Hält die ETFs mit dem stärksten 6-Monats-Trend, prüft freitags, im Abwärtstrend Cash. Im Rückblick-Test die robustere Variante."
        else "Kauft kurze Rücksetzer, verkauft nach Erholung. Im Rückblick-Test ohne Vorteil, nur zum Vergleich.",
            color = pal.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))

        Label("Verlust-Stopp (vom Budget)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in listOf(0.10, 0.15, 0.20, 0.30, 1.0)) {
                FilterChip(selected = settings.haltPct == v, onClick = { vm.saveSettings(settings.copy(haltPct = v)) },
                    label = { Text(if (v >= 1.0) "aus" else "−${(v * 100).toInt()} %") })
            }
        }

        SectionTitle("Werteliste")
        val slotMoney = state.budget / Strategy.slotCount(settings.toEngine().copy(budget = state.budget))
        for (inst in Universe.default) {
            val price = state.lastPrices[inst.isin]
            val shares = price?.let { (slotMoney / it).toInt() }
            ListRow(inst.name, inst.isin, price?.let { eur(it) } ?: "–",
                shares?.let { if (it >= 1) "$it Anteile möglich" else "zu teuer" }, null)
        }
        Text("Kurse erscheinen nach der ersten Wochenprüfung.", color = pal.muted, style = MaterialTheme.typography.bodyMedium)

        SectionTitle("Scalable-Anmeldung")
        Text(when (vm.sessionOk) {
            true -> "Angemeldet, nur lesend (Orders gesperrt)." + (login.validUntil?.let { " Gültig bis ${it.local().format(dateTime)} Uhr." } ?: "")
            false -> "Nicht angemeldet."
            null -> "Prüfe …"
        }, style = MaterialTheme.typography.bodyLarge)
        vm.loginUrl?.let { url ->
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp), colors = CardDefaults.cardColors(containerColor = pal.card)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Code: ${vm.loginCode ?: "–"}", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { openUrl(url) }, shape = RoundedCornerShape(50)) { Text("Im Browser anmelden") }
                    Text("Im Browser anmelden und bestätigen, dann zurückkehren. Die App wartet bis zu 15 Minuten.",
                        color = pal.muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(onClick = { vm.login() }, enabled = vm.busy == null, shape = RoundedCornerShape(50)) { Text("Anmelden") }
            OutlinedButton(onClick = { vm.logout() }, enabled = vm.busy == null, shape = RoundedCornerShape(50)) { Text("Abmelden") }
        }

        SectionTitle("Diagnose")
        TextButton(onClick = { showDiag = !showDiag }) { Text(if (showDiag) "Ausblenden" else "Einblenden") }
        if (showDiag) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val e = vm.busy == null
                OutlinedButton({ vm.diag("Version", "--version") }, enabled = e) { Text("Version") }
                OutlinedButton({ vm.diag("Wer bin ich", "whoami", "--json") }, enabled = e) { Text("Wer bin ich") }
                OutlinedButton({ vm.diag("Kurs", "broker", "quote", "--isin", Universe.BENCHMARK, "--json") }, enabled = e) { Text("Kurs MSCI World") }
            }
            SelectionContainer {
                Text(vm.diagLog, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp))
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text("Simulation neu starten?") },
        text = { Text("Der bisherige Verlauf wird gelöscht. Neuer Topf: ${eur(settings.budget)}.") },
        confirmButton = { TextButton(onClick = { vm.resetSimulation(); confirmReset = false }) { Text("Neu starten") } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Abbrechen") } },
    )
}

// ───────────────────────────── Bausteine ─────────────────────────────

@Composable
private fun SectionTitle(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 28.dp, bottom = 8.dp))

@Composable
private fun Label(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = LocalPalette.current.muted,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))

@Composable
private fun <T> Segmented(options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (label, value) ->
            SegmentedButton(selected = value == selected, onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size)) { Text(label) }
        }
    }
}

@Composable
private fun ListRow(title: String, subtitle: String?, value: String, valueSub: String?, valueColor: Color?) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, color = pal.muted, style = MaterialTheme.typography.bodyMedium) }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(value, style = MaterialTheme.typography.bodyLarge)
            valueSub?.let { Text(it, color = valueColor ?: pal.muted, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    HorizontalDivider(color = pal.line)
}

@Composable
private fun Banner(text: String, action: String? = null, onAction: () -> Unit = {}) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(14.dp)).background(pal.simBadge).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        action?.let { TextButton(onClick = onAction) { Text(it) } }
    }
}
