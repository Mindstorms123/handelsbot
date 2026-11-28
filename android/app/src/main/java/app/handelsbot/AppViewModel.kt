package app.handelsbot

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.handelsbot.engine.Universe
import kotlinx.coroutines.launch
import java.time.Instant

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val sc = ScCli(app)
    val store = Store.get(app)

    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var loginUrl by mutableStateOf<String?>(null)
        private set
    var loginCode by mutableStateOf<String?>(null)
        private set
    var diagLog by mutableStateOf("")
        private set
    /** null = unbekannt, true/false nach whoami */
    var sessionOk by mutableStateOf<Boolean?>(null)
        private set

    init { refreshSession() }

    private fun task(label: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        viewModelScope.launch {
            try { block() } finally { busy = null }
        }
    }

    fun refreshSession() = viewModelScope.launch {
        sessionOk = runCatching { Market(sc).whoami(); true }.getOrElse { false }
    }

    fun check(force: Boolean) = task(if (force) "Wochenprüfung läuft …" else "Prüfung läuft …") {
        message = Simulator(getApplication()).check(force).summary
    }

    fun login() = task("Anmeldung läuft …") {
        val app = getApplication<Application>()
        KeepAliveService.start(app) // Netz behalten, während im Browser bestätigt wird
        try {
            var nextIsUrl = false
            val result = sc.run("login", "--local-read-only", timeoutSeconds = 900) { line ->
                when {
                    line.startsWith("Open this URL") -> nextIsUrl = true
                    nextIsUrl && line.startsWith("https://") -> { loginUrl = line.trim(); nextIsUrl = false }
                    line.startsWith("Verify the code") ->
                        loginCode = line.removePrefix("Verify the code").removeSuffix("in your browser.").trim()
                }
            }
            if (result.ok) {
                store.saveLogin(LoginInfo(Instant.now()))
                message = "Angemeldet (nur lesen)."
            } else {
                message = "Anmeldung fehlgeschlagen: " + (result.stderr.ifBlank { result.stdout }).trim().takeLast(200)
            }
        } finally {
            KeepAliveService.stop(app)
            loginUrl = null
            loginCode = null
            refreshSession()
        }
    }

    fun logout() = task("Abmelden …") {
        sc.run("logout", "--json")
        store.saveLogin(LoginInfo())
        refreshSession()
    }

    fun saveSettings(s: UserSettings) { store.saveSettings(s); message = "Gespeichert." }

    /** Neue Simulation mit dem eingestellten Höchstbetrag. Der alte Verlauf wird verworfen. */
    fun resetSimulation() {
        store.saveState(PaperState.fresh(store.settings.value.budget))
        message = "Simulation neu gestartet mit %.0f €.".format(store.settings.value.budget)
    }

    fun resumeAfterHalt() = store.update { it.copy(halted = false, haltBase = it.equity) }

    fun diag(label: String, vararg args: String) = task(label) {
        val start = System.currentTimeMillis()
        val r = sc.run(*args)
        diagLog = ("▶ sc ${args.joinToString(" ")}\n${r.stdout.trim().take(4000)}\n" +
            (if (r.stderr.isNotBlank()) "stderr: ${r.stderr.trim().take(1500)}\n" else "") +
            "■ Exit ${r.exitCode}, ${System.currentTimeMillis() - start} ms\n\n" + diagLog).take(30_000)
    }

    val names = Universe.default.associate { it.isin to it.name }
}
