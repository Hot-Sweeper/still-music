package app.still.music

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import app.still.music.plugins.PluginError

/**
 * Why a song could not play, in the source's own words, short enough for a toast: what the home said when it
 * could not stream a found song ("Could not reach this song: ..." from /api/web/stream, the source's last line,
 * often one of its programs'), or what a plugin on this phone said. Null when nothing useful was said.
 */
object PlayFailure {
    @OptIn(UnstableApi::class)
    fun reason(error: Throwable): String? {
        var e: Throwable? = error
        while (e != null) {
            when (e) {
                is HttpDataSource.InvalidResponseCodeException -> return clean(String(e.responseBody, Charsets.UTF_8))
                is PluginError -> return clean(e.message.orEmpty())
            }
            e = e.cause
        }
        return null
    }

    /** One line, without the home's lead-in and a program's "ERROR: [site] <id>:" prefix, at most 140 characters. */
    internal fun clean(said: String): String? {
        val line = said.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        val plain = line.removePrefix("Could not reach this song:").trim()
            .replace(Regex("^ERROR:\\s*(\\[[^\\]]+\\]\\s*)?([\\w-]+:\\s*)?"), "").trim()
        if (plain.isEmpty() || plain.startsWith("<")) return null
        val short = if (plain.length > 140) plain.take(139).trimEnd() + "…" else plain
        return short.trimEnd('.') + "."
    }
}
