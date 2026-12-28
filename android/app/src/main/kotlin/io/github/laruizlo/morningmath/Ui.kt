package io.github.laruizlo.morningmath

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.Toast
import java.util.concurrent.Executors

private val WORK = Executors.newSingleThreadExecutor()
private val MAIN = Handler(Looper.getMainLooper())

/** Runs [work] off the main thread, then [done] on it, unless the screen is gone by then. */
fun <T> Activity.inBackground(work: () -> T, done: (Result<T>) -> Unit) {
    WORK.execute {
        val result = runCatching(work)
        result.onFailure { Log.w("MorningMath", "Couldn't reach the config", it) }
        MAIN.post { if (!isDestroyed) done(result) }
    }
}

fun keepClearOfSystemBars(root: View) {
    if (Build.VERSION.SDK_INT < 30) return // older versions already do this
    root.setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
        )
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        WindowInsets.CONSUMED
    }
}

fun Activity.openWebPage(link: Uri) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
    }
}

/** Saves a change to the digest settings, and first asks for access to GitHub if there is none. */
fun Activity.changeConfig(
    store: ConfigStore,
    message: String,
    change: (DigestConfig) -> DigestConfig,
    onBusy: (Boolean) -> Unit,
    done: (DigestConfig) -> Unit,
) {
    if (store.token == null) {
        askForAccess(store) { changeConfig(store, message, change, onBusy, done) }
        return
    }
    onBusy(true)
    inBackground({ store.update(message, change) }) { result ->
        onBusy(false)
        result.onSuccess {
            Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_LONG).show()
            done(it)
        }.onFailure { error ->
            // Without the right access, GitHub answers that the file doesn't exist or can't be changed.
            val denied = error is GitHubException && error.status in listOf(401, 403, 404)
            val dialog = AlertDialog.Builder(this)
                .setTitle(R.string.not_saved)
                .setMessage(if (denied) R.string.access_refused else R.string.not_saved_text)
                .setNegativeButton(android.R.string.cancel, null)
            if (denied) {
                dialog.setPositiveButton(R.string.access_change) { _, _ ->
                    askForAccess(store) { changeConfig(store, message, change, onBusy, done) }
                }
            } else {
                dialog.setPositiveButton(R.string.try_again) { _, _ -> changeConfig(store, message, change, onBusy, done) }
            }
            dialog.show()
        }
    }
}

/** Asks for a GitHub token that may change the digests' repo, and nothing else. */
fun Activity.askForAccess(store: ConfigStore, done: () -> Unit) {
    val (owner, repo) = getString(R.string.digest_repo).split("/")
    val view = layoutInflater.inflate(R.layout.dialog_access, null)
    view.findViewById<android.widget.TextView>(R.id.steps).text = getString(R.string.access_steps, repo)
    val field = view.findViewById<EditText>(R.id.token)
    view.findViewById<View>(R.id.create).setOnClickListener {
        openWebPage(
            Uri.parse("https://github.com/settings/personal-access-tokens/new").buildUpon()
                .appendQueryParameter("name", getString(R.string.app_name) + " app")
                .appendQueryParameter("target_name", owner)
                .appendQueryParameter("expires_in", "366")
                .appendQueryParameter("contents", "write")
                .build(),
        )
    }
    val dialog = AlertDialog.Builder(this)
        .setTitle(R.string.access)
        .setView(view)
        .setPositiveButton(R.string.access_use, null)
        .setNegativeButton(android.R.string.cancel, null)
    if (store.token != null) {
        dialog.setNeutralButton(R.string.access_forget) { _, _ ->
            store.token = null
            recreate()
        }
    }
    val shown = dialog.show()
    // Set here so that an empty field doesn't close the dialog.
    shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val token = field.text.toString().trim()
        if (token.isEmpty() || token.any { it.isWhitespace() || it.code !in 33..126 }) {
            field.error = getString(R.string.access_empty)
        } else {
            store.token = token
            shown.dismiss()
            done()
        }
    }
}
