package fr.tzimmer.indexnotes.data.log

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Une entrée du journal : quand, et quoi. */
data class LogEntry(
  val at: Long,
  val message: String,
)

/** Masque ce qui ressemble à un jeton (Bearer, jetons Google « ya29… »), au cas où une erreur en citerait un. */
fun redactSecrets(message: String): String =
  message
    .replace(Regex("""Bearer\s+[A-Za-z0-9._\-]+"""), "Bearer ***")
    .replace(Regex("""ya29\.[A-Za-z0-9._\-]+"""), "ya29.***")

/** Les [max] dernières lignes : le journal ne grossit jamais au-delà. */
fun keepLast(
  lines: List<String>,
  max: Int,
): List<String> = if (lines.size <= max) lines else lines.takeLast(max)

/**
 * Le journal de l'app, sur le téléphone seulement : synchronisations, erreurs, suppressions
 * définitives. Jamais le contenu d'une note ni un jeton. Lisible dans l'app pour comprendre
 * une synchronisation qui échoue ; les [MAX_ENTRIES] dernières entrées sont gardées.
 */
@Singleton
class AppLog
  @Inject
  constructor(
    @ApplicationContext context: Context,
  ) {
    private val file = File(context.filesDir, "journal.txt")
    private val lock = Any()
    private val _entries = MutableStateFlow(read())

    /** Les entrées, de la plus récente à la plus ancienne. */
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun log(message: String) {
      val line = "${System.currentTimeMillis()}\t${redactSecrets(message).replace('\n', ' ')}"
      synchronized(lock) {
        val lines = keepLast((if (file.exists()) file.readLines() else emptyList()) + line, MAX_ENTRIES)
        file.writeText(lines.joinToString("\n", postfix = "\n"))
        _entries.value = parse(lines)
      }
    }

    fun clear() {
      synchronized(lock) {
        file.delete()
        _entries.value = emptyList()
      }
    }

    private fun read(): List<LogEntry> = if (file.exists()) parse(file.readLines()) else emptyList()

    private fun parse(lines: List<String>): List<LogEntry> =
      lines
        .mapNotNull { line ->
          val tab = line.indexOf('\t')
          if (tab < 0) return@mapNotNull null
          line.substring(0, tab).toLongOrNull()?.let { LogEntry(it, line.substring(tab + 1)) }
        }.reversed()

    companion object {
      const val MAX_ENTRIES = 300

      fun format(at: Long): String = SimpleDateFormat("dd/MM HH:mm:ss", Locale.FRANCE).format(Date(at))
    }
  }
