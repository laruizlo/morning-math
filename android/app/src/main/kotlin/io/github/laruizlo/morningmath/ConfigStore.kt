package io.github.laruizlo.morningmath

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Base64

/** Reads and changes the config that the digests are made with. It lives in the digests' GitHub repo. */
class ConfigStore(
    context: Context,
    private val request: (method: String, path: String, body: String?, token: String?) -> String = network,
) {
    private val path =
        "repos/${context.getString(R.string.digest_repo)}/contents/${context.getString(R.string.digest_config)}"
    private val copy = File(context.filesDir, "config.yml")

    // Kept out of backups, because it can change the repo.
    private val tokenFile = File(context.noBackupFilesDir, "github_token")

    var token: String?
        get() = if (tokenFile.exists()) tokenFile.readText() else null
        set(value) {
            if (value == null) tokenFile.delete() else tokenFile.writeText(value)
        }

    /** The config as this phone last saw it. */
    fun cached(): DigestConfig? = if (copy.exists()) runCatching { DigestConfig(copy.readText()) }.getOrNull() else null

    fun download(): DigestConfig = fetch().first.also { copy.writeText(it.text) }

    /** Makes a change to the latest config, so that changes made elsewhere are kept. */
    fun update(message: String, change: (DigestConfig) -> DigestConfig): DigestConfig {
        val token = checkNotNull(token) { "no GitHub token" }
        val (latest, sha) = fetch()
        val changed = change(latest)
        if (changed.text != latest.text) {
            val body = JSONObject()
                .put("message", message)
                .put("content", Base64.getEncoder().encodeToString(changed.text.encodeToByteArray()))
                .put("sha", sha) // GitHub refuses the change if the file is no longer this one
            request("PUT", path, body.toString(), token)
        }
        copy.writeText(changed.text)
        return changed
    }

    private fun fetch(): Pair<DigestConfig, String> {
        val answer = try {
            request("GET", path, null, token)
        } catch (e: GitHubException) {
            if (token == null || e.status != 401) throw e
            request("GET", path, null, null) // the file is public, so an expired token shouldn't hide it
        }
        val file = JSONObject(answer)
        val text = Base64.getMimeDecoder().decode(file.getString("content")).decodeToString()
        return DigestConfig(text) to file.getString("sha")
    }

    companion object {
        /** Replaced in tests. */
        internal var network: (String, String, String?, String?) -> String = GitHub::request
    }
}
