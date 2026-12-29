package io.github.laruizlo.morningmath

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDate

/**
 * The papers on this phone: a copy of the latest digests, and the papers that were saved.
 * Everything is read from files, so it works offline. [sync] is the only part that uses the network.
 */
class Library(context: Context, private val get: (path: String) -> String = ::fromGitHub) {
    private val repo = context.getString(R.string.digest_repo)
    private val folder = context.getString(R.string.digest_folder)
    private val daysFolder = File(context.filesDir, "days").apply { mkdirs() }
    private val savedFile = AtomicFile(File(context.filesDir, "saved.json"))

    /** The days on this phone, newest first. */
    fun days(): List<Day> = synchronized(LOCK) {
        stored().entries.sortedByDescending { it.key }.mapNotNull { (date, file) ->
            // A file that can't be read is left out, so that it doesn't hide the other days.
            runCatching { parseDay(date, file.readText()) }.getOrNull()
        }.filter { it.papers.isNotEmpty() }
    }

    /**
     * Downloads the latest days that are new or have changed, and returns the papers that weren't
     * here before. The first time there is nothing to compare with, so it returns no papers.
     */
    fun sync(): List<Paper> = synchronized(SYNC_LOCK) {
        val listing = JSONObject(get("repos/$repo/git/trees/HEAD:$folder")).getJSONArray("tree")
        val latest = List(listing.length()) { listing.getJSONObject(it) }
            .mapNotNull { entry -> dateOf(entry.getString("path"), ".md")?.let { it to entry.getString("sha") } }
            .sortedByDescending { it.first }
            .take(DAYS_KEPT)
        val before = days()
        val known = before.flatMapTo(HashSet()) { day -> day.papers.map { it.link } }
        val fresh = mutableListOf<Paper>()
        for ((date, sha) in latest) {
            val file = File(daysFolder, "$date.$sha.md")
            if (file.exists()) continue
            val text = get("repos/$repo/git/blobs/$sha")
            val day = parseDay(date, text)
            synchronized(LOCK) {
                val old = stored()[date]
                val temporary = File(daysFolder, "download.tmp")
                temporary.writeText(text)
                if (!temporary.renameTo(file)) throw IOException("can't save $file")
                old?.delete()
            }
            fresh += day.papers.filter { it.link !in known }
        }
        val kept = latest.map { it.first }.toSet()
        synchronized(LOCK) { stored().forEach { (date, file) -> if (date !in kept) file.delete() } }
        if (before.isEmpty()) emptyList() else fresh
    }

    /** The saved papers, latest first. They are whole copies, so they stay after their day is gone. */
    fun saved(): List<Paper> {
        if (!savedFile.baseFile.exists()) return emptyList()
        val json = JSONArray(savedFile.readFully().decodeToString())
        return List(json.length()) { Paper.fromJson(json.getJSONObject(it)) }
    }

    fun setSaved(paper: Paper, save: Boolean) {
        val others = saved().filter { it.link != paper.link }
        val papers = if (save) listOf(paper) + others else others
        val stream = savedFile.startWrite()
        try {
            stream.write(JSONArray(papers.map { it.toJson() }).toString().encodeToByteArray())
            savedFile.finishWrite(stream)
        } catch (e: IOException) {
            savedFile.failWrite(stream)
            throw e
        }
    }

    /** Files are named after their date and content hash, such as `2026-12-24.<sha>.md`. */
    private fun stored(): Map<LocalDate, File> = daysFolder.listFiles().orEmpty()
        .mapNotNull { file -> dateOf(file.name.substringBefore('.'), "")?.let { it to file } }
        .toMap()

    private fun dateOf(name: String, suffix: String): LocalDate? =
        if (name.endsWith(suffix)) runCatching { LocalDate.parse(name.removeSuffix(suffix)) }.getOrNull() else null

    companion object {
        /** GitHub allows 60 requests an hour without an account, and the first sync needs one for each day. */
        const val DAYS_KEPT = 30
        private val LOCK = Any()
        private val SYNC_LOCK = Any()
    }
}

private fun fromGitHub(path: String): String {
    val connection = URI("https://api.github.com/$path").toURL().openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("User-Agent", "morning-math-android")
        // Files arrive as they are, and listings still arrive as JSON.
        connection.setRequestProperty("Accept", "application/vnd.github.raw+json")
        if (connection.responseCode != 200) throw IOException("GitHub answered ${connection.responseCode} for $path")
        return connection.inputStream.use { it.readBytes().decodeToString() }
    } finally {
        connection.disconnect()
    }
}
