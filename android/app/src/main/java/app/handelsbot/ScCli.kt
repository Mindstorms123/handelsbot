package app.handelsbot

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Ruft die eingebaute Scalable-CLI (`sc`, für Android gebaut) als eigenen Prozess auf.
 *
 * Die CLI liegt als libsc.so im nativeLibraryDir der App, weil Android nur von dort
 * ausführbare Dateien startet. HOME zeigt in den privaten App-Speicher, dort legt die
 * CLI unter .config/scalable-cli Sitzung, Signierschlüssel und config.toml ab.
 */
class ScCli(context: Context) {

    private val binary = File(context.applicationInfo.nativeLibraryDir, "libsc.so")
    private val home = context.filesDir

    data class Result(val exitCode: Int, val stdout: String, val stderr: String) {
        val ok get() = exitCode == 0
    }

    /** Startet `sc` mit den Argumenten. onLine erhält die Ausgabe Zeile für Zeile (für den Login). */
    suspend fun run(
        vararg args: String,
        timeoutSeconds: Long = 60,
        onLine: ((String) -> Unit)? = null,
    ): Result = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(listOf(binary.absolutePath) + args)
            .directory(home)
            .apply {
                environment().apply {
                    clear()
                    put("HOME", home.absolutePath)
                    put("TERM", "dumb")
                    put("NO_COLOR", "1")
                    put("TMPDIR", File(home, "tmp").apply { mkdirs() }.absolutePath)
                }
            }
            .start()

        val stdoutText = StringBuffer()
        val stderrText = StringBuffer()
        val readers = listOf(
            process.inputStream to stdoutText,
            process.errorStream to stderrText,
        ).map { (stream, target) ->
            Thread {
                stream.bufferedReader().forEachLine {
                    target.append(it).append('\n')
                    onLine?.invoke(it)
                }
            }.apply { start() }
        }

        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        readers.forEach { it.join(2_000) }
        Result(
            exitCode = if (finished) process.exitValue() else -1,
            stdout = stdoutText.toString(),
            stderr = if (finished) stderrText.toString() else "$stderrText\nZeitlimit überschritten",
        )
    }

    fun isInstalled() = binary.canExecute()
}
