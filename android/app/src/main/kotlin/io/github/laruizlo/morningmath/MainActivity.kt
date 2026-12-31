package io.github.laruizlo.morningmath

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var library: Library
    private lateinit var adapter: PaperAdapter
    private val main = Handler(Looper.getMainLooper())

    private var days = emptyList<Day>()
    private var saved = emptyList<Paper>()
    private var showSaved = false
    private var source: String? = null // null shows every source
    private var searching = false
    private var onBack: Any? = null // an OnBackInvokedCallback, which older versions don't have
    private var checking = false
    private var failed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_main)
        keepClearOfSystemBars(findViewById(R.id.root))
        library = Library(applicationContext)
        showSaved = state?.getBoolean("showSaved") ?: false
        source = state?.getString("source")

        adapter = PaperAdapter(this, onOpen = ::open, onShare = ::share, onStar = ::setSaved)
        findViewById<ListView>(R.id.list).adapter = adapter
        findViewById<View>(R.id.tab_papers).setOnClickListener { showTab(saved = false) }
        findViewById<View>(R.id.tab_saved).setOnClickListener { showTab(saved = true) }
        findViewById<View>(R.id.refresh).setOnClickListener { refresh() }
        findViewById<View>(R.id.settings).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        findViewById<View>(R.id.search).setOnClickListener { openSearch() }
        findViewById<View>(R.id.search_close).setOnClickListener { closeSearch() }
        val query = findViewById<EditText>(R.id.query)
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(text: Editable) {
                render()
                findViewById<ListView>(R.id.list).setSelection(0)
            }
        })
        query.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) hideKeyboard()
            action == EditorInfo.IME_ACTION_SEARCH
        }
        // The field restores its own text.
        if (state?.getBoolean("searching") == true) setSearching(true)

        CheckService.schedule(this)
        if (state == null && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    override fun onStart() {
        super.onStart()
        getSystemService(NotificationManager::class.java).cancel(CheckService.NOTIFICATION)
        saved = library.saved()
        refresh()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBoolean("showSaved", showSaved)
        state.putString("source", source)
        state.putBoolean("searching", searching)
    }

    /** Shows what is on the phone right away, then what the check brings. */
    private fun refresh() {
        if (checking) return
        checking = true
        render()
        WORK.execute {
            load()
            val result = runCatching { library.sync() }
            result.onFailure { Log.w("MorningMath", "Couldn't check for new papers", it) }
            main.post {
                checking = false
                failed = result.isFailure
            }
            load()
        }
    }

    private fun load() {
        val newDays = library.days()
        main.post {
            days = newDays
            render()
        }
    }

    private fun setSaved(paper: Paper, save: Boolean) {
        library.setSaved(paper, save)
        saved = library.saved()
        render()
    }

    @Deprecated("Android 13 and later use the callback instead")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (searching) closeSearch() else super.onBackPressed()
    }

    private fun openSearch() {
        setSearching(true)
        val query = findViewById<EditText>(R.id.query)
        query.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(query, 0)
    }

    private fun closeSearch() {
        hideKeyboard()
        setSearching(false)
        findViewById<EditText>(R.id.query).text.clear() // this shows every paper again
    }

    private fun hideKeyboard() {
        val query = findViewById<View>(R.id.query)
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(query.windowToken, 0)
        query.clearFocus()
    }

    private fun setSearching(on: Boolean) {
        searching = on
        findViewById<View>(R.id.title_bar).visibility = if (on) View.GONE else View.VISIBLE
        findViewById<View>(R.id.search_bar).visibility = if (on) View.VISIBLE else View.GONE
        if (Build.VERSION.SDK_INT < 33) return
        // Registered only during a search, so that at other times back leaves the app as usual.
        (onBack as OnBackInvokedCallback?)?.let(onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
        onBack = if (on) {
            OnBackInvokedCallback(::closeSearch).also {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        } else {
            null
        }
    }

    private fun showTab(saved: Boolean) {
        showSaved = saved
        source = null
        render()
        findViewById<ListView>(R.id.list).setSelection(0)
    }

    private fun render() {
        findViewById<View>(R.id.tab_papers).isSelected = !showSaved
        findViewById<View>(R.id.tab_saved).isSelected = showSaved
        findViewById<View>(R.id.progress).visibility = if (checking) View.VISIBLE else View.GONE
        findViewById<View>(R.id.refresh).visibility = if (checking) View.GONE else View.VISIBLE

        val all = if (showSaved) saved else days.flatMap { it.papers }
        val sources = all.map { it.source }.distinct().sorted()
        if (source !in sources) source = null
        renderSources(sources)

        val search = Search(findViewById<EditText>(R.id.query).text.toString())
        fun isShown(paper: Paper) = (source == null || paper.source == source) && search.matches(paper)
        val rows = if (showSaved) {
            saved.filter(::isShown).map { Row.Entry(it) }
        } else {
            days.flatMap { day ->
                val papers = day.papers.filter(::isShown)
                if (papers.isEmpty()) emptyList() else listOf(Row.Heading(day.date)) + papers.map { Row.Entry(it) }
            }
        }
        adapter.show(rows, saved.mapTo(HashSet()) { it.link })

        val notice = findViewById<TextView>(R.id.notice)
        notice.setText(R.string.offline)
        notice.visibility = if (failed && !showSaved && days.isNotEmpty()) View.VISIBLE else View.GONE
        val empty = findViewById<TextView>(R.id.empty)
        empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        empty.setText(
            when {
                all.isNotEmpty() -> R.string.empty_search
                showSaved -> R.string.empty_saved
                checking -> R.string.empty_loading
                failed -> R.string.offline_empty
                else -> R.string.empty_papers
            },
        )
    }

    private fun renderSources(sources: List<String>) {
        val row = findViewById<ViewGroup>(R.id.sources)
        val choices = if (sources.size > 1) listOf<String?>(null) + sources else emptyList()
        if (row.childCount != choices.size || choices.indices.any { row.getChildAt(it).tag != choices[it] }) {
            row.removeAllViews()
            for (choice in choices) {
                val chip = layoutInflater.inflate(R.layout.source_chip, row, false)
                chip.tag = choice
                chip.findViewById<TextView>(R.id.label).text = choice ?: getString(R.string.all_sources)
                chip.setOnClickListener {
                    source = choice
                    render()
                    findViewById<ListView>(R.id.list).setSelection(0)
                }
                row.addView(chip)
            }
        }
        choices.forEachIndexed { i, choice -> row.getChildAt(i).isSelected = choice == source }
    }

    private fun open(paper: Paper) {
        val link = Uri.parse(paper.link)
        // Links come from outside feeds, so only web pages are opened.
        if (link.scheme != "https" && link.scheme != "http") return
        openWebPage(link)
    }

    private fun share(paper: Paper) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, plainTex(paper.title))
            .putExtra(Intent.EXTRA_TEXT, "${plainTex(paper.title)}\n${paper.link}")
        startActivity(Intent.createChooser(send, null))
    }

    private companion object {
        val WORK = Executors.newSingleThreadExecutor()
    }
}
