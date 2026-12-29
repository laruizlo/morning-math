package io.github.laruizlo.morningmath

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

class GitHubException(val status: Int, path: String) : IOException("GitHub answered $status for $path")

object GitHub {
    /** Files arrive as they are, and listings still arrive as JSON. */
    fun get(path: String): String = send("GET", path, "application/vnd.github.raw+json", null, null)

    fun request(method: String, path: String, body: String?, token: String?): String =
        send(method, path, "application/vnd.github+json", body, token)

    private fun send(method: String, path: String, accept: String, body: String?, token: String?): String {
        val connection = URI("https://api.github.com/$path").toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "morning-math-android")
            connection.setRequestProperty("Accept", accept)
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.encodeToByteArray()) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw GitHubException(status, path)
            return connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    }
}
