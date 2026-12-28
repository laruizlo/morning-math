package io.github.laruizlo.morningmath

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

/** Edits the filter of one source, or adds a source. */
class SourceActivity : Activity() {
    private lateinit var store: ConfigStore
    private lateinit var original: SourceSettings
    private var isNew = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = ConfigStore(this)
        val sources = store.cached()?.sources.orEmpty()
        val new = SourceSettings.NEW.find { it.type == intent.getStringExtra(NEW) }
        isNew = new != null
        // A new source starts with the topics of the first one, because without any it would bring every paper.
        original = new?.copy(any = sources.firstOrNull()?.any.orEmpty(), none = sources.firstOrNull()?.none.orEmpty())
            ?: sources.find { it.name == intent.getStringExtra(NAME) }
            ?: return finish() // removed elsewhere in the meantime

        setContentView(R.layout.activity_source)
        keepClearOfSystemBars(findViewById(R.id.root))
        findViewById<TextView>(R.id.heading).text = original.name
        findViewById<View>(R.id.back).setOnClickListener { leave() }
        findViewById<View>(R.id.save).setOnClickListener { save() }
        findViewById<View>(R.id.remove).apply {
            visibility = if (isNew || sources.size < 2) View.GONE else View.VISIBLE
            setOnClickListener { confirmRemoval() }
        }
        val hasSubjects = if (original.subjectsKey == null) View.GONE else View.VISIBLE
        findViewById<View>(R.id.subjects).visibility = hasSubjects
        findViewById<TextView>(R.id.subjects_label).apply {
            visibility = hasSubjects
            setText(if (original.type == "arxiv") R.string.categories else R.string.feeds)
        }
        if (state == null) { // otherwise the fields bring back what was typed
            fill(R.id.any, original.any)
            fill(R.id.all, original.all)
            fill(R.id.none, original.none)
            fill(R.id.authors, original.authors)
            fill(R.id.subjects, original.subjects)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::leave)
        }
    }

    @Deprecated("Android 13 and later use the callback instead")
    override fun onBackPressed() = leave()

    private fun fill(field: Int, lines: List<String>) = findViewById<EditText>(field).setText(lines.joinToString("\n"))

    private fun lines(field: Int, vararg separators: String) = findViewById<EditText>(field).text.toString()
        .split("\n", *separators).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun entered() = original.copy(
        any = lines(R.id.any, ","),
        all = lines(R.id.all, ","),
        none = lines(R.id.none, ","),
        authors = lines(R.id.authors),
        subjects = lines(R.id.subjects, ","),
    )

    private fun save() {
        val settings = entered()
        if (settings.subjectsKey != null && (settings.subjects.isEmpty() || !settings.subjects.all(SUBJECT::matches))) {
            findViewById<EditText>(R.id.subjects).apply {
                error = getString(R.string.subjects_wrong)
                requestFocus()
            }
            return
        }
        when {
            isNew -> change("Add ${settings.name} to Morning Math") { it.plus(settings) }
            settings == original -> finish()
            else -> change("Change what Morning Math finds on ${settings.name}") { it.withSource(settings) }
        }
    }

    private fun confirmRemoval() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.remove_question, original.name))
            .setMessage(R.string.remove_text)
            .setPositiveButton(R.string.remove) { _, _ ->
                change("Remove ${original.name} from Morning Math") { it.minus(original.name) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun change(message: String, change: (DigestConfig) -> DigestConfig) = changeConfig(
        store, message, change,
        onBusy = { busy ->
            findViewById<View>(R.id.save).isEnabled = !busy
            findViewById<View>(R.id.remove).isEnabled = !busy
            findViewById<View>(R.id.progress).visibility = if (busy) View.VISIBLE else View.GONE
        },
        done = { finish() },
    )

    private fun leave() {
        if (entered() == original) return finish()
        AlertDialog.Builder(this)
            .setTitle(R.string.discard_question)
            .setPositiveButton(R.string.discard) { _, _ -> finish() }
            .setNegativeButton(R.string.keep_editing, null)
            .show()
    }

    companion object {
        const val NAME = "name"
        const val NEW = "new"

        /** Such as `cs.CR`, `quant-ph` or `all`. */
        private val SUBJECT = Regex("[a-z-]+(\\.[A-Za-z-]+)?")
    }
}
