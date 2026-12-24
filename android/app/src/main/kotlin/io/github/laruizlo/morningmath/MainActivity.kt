package io.github.laruizlo.morningmath

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var library: Library
    private lateinit var adapter: PaperAdapter
    private val main = Handler(Looper.getMainLooper())

    private var days = emptyList<Day>()
    private var saved = emptyList<Paper>()
    private var showSaved = false
    private var source: String? = null // null shows every source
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
                showSaved -> R.string.empty_saved
                checking -> R.string.empty_loading
                failed -> R.string.offline_empty
                else -> R.string.empty_papers
            },
        )
    }

    private fun isShown(paper: Paper) = source == null || paper.source == source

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
        try {
            startActivity(Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(paper: Paper) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, plainTex(paper.title))
            .putExtra(Intent.EXTRA_TEXT, "${plainTex(paper.title)}\n${paper.link}")
        startActivity(Intent.createChooser(send, null))
    }

    private fun keepClearOfSystemBars(root: View) {
        if (Build.VERSION.SDK_INT < 30) return // older versions already do this
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }
    }

    private companion object {
        val WORK = Executors.newSingleThreadExecutor()
    }
}
