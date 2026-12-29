package io.github.laruizlo.morningmath

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import android.widget.TextView

class SettingsActivity : Activity() {
    private lateinit var preferences: Preferences
    private lateinit var store: ConfigStore
    private var config: DigestConfig? = null
    private var busy = false
    private var failed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_settings)
        keepClearOfSystemBars(findViewById(R.id.root))
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        preferences = Preferences(this)
        store = ConfigStore(this)
    }

    override fun onStart() {
        super.onStart()
        config = store.cached()
        setBusy(true)
        inBackground({ store.download() }) { result ->
            failed = result.isFailure
            result.onSuccess { config = it }
            setBusy(false)
        }
    }

    private fun setBusy(busy: Boolean) {
        this.busy = busy
        render()
    }

    private fun render() {
        findViewById<View>(R.id.progress).visibility = if (busy) View.VISIBLE else View.GONE
        renderDigest(findViewById<ViewGroup>(R.id.digest_rows).apply { removeAllViews() })
        renderPhone(findViewById<ViewGroup>(R.id.phone_rows).apply { removeAllViews() })
    }

    /** The settings that the digests are made with, which the website shares. */
    private fun renderDigest(rows: ViewGroup) {
        val config = config
        val notice = findViewById<TextView>(R.id.notice)
        notice.visibility = if (failed || config == null) View.VISIBLE else View.GONE
        notice.setText(
            when {
                !failed -> R.string.settings_loading
                config == null -> R.string.settings_unavailable
                else -> R.string.settings_offline
            },
        )
        if (config != null) {
            for (source in config.sources) {
                addRow(rows, source.name, describe(source)) {
                    startActivity(Intent(this, SourceActivity::class.java).putExtra(SourceActivity.NAME, source.name))
                }
            }
            val missing = SourceSettings.NEW.filter { new ->
                config.sources.none { it.type == new.type || it.name == new.name }
            }
            if (missing.isNotEmpty()) {
                addRow(rows, getString(R.string.add_source), null) {
                    choose(R.string.add_source, missing.map { it.name }, -1) { i ->
                        startActivity(Intent(this, SourceActivity::class.java).putExtra(SourceActivity.NEW, missing[i].type))
                    }
                }
            }
            val known = SCHEDULES.keys.indexOf(config.schedule)
            val schedules = SCHEDULES.values.map { getString(it) }
            addRow(rows, getString(R.string.schedule), schedules.getOrNull(known) ?: config.schedule) {
                choose(R.string.schedule, schedules, known) { i ->
                    val schedule = SCHEDULES.keys.elementAt(i)
                    changeConfig(
                        store, "Change the digest days", { it.withSchedule(schedule) }, ::setBusy,
                    ) { this.config = it; render() }
                }
            }
        }
        addRow(rows, getString(R.string.access), getString(if (store.token == null) R.string.access_missing else R.string.access_set)) {
            askForAccess(store, ::render)
        }
    }

    private fun describe(source: SourceSettings): String {
        val parts = listOfNotNull(
            source.any.takeIf { it.isNotEmpty() }?.joinToString(", "),
            source.all.takeIf { it.isNotEmpty() }?.let { getString(R.string.with_all, it.joinToString(", ")) },
            source.none.takeIf { it.isNotEmpty() }?.let { getString(R.string.without, it.joinToString(", ")) },
            source.authors.takeIf { it.isNotEmpty() }?.let { getString(R.string.by_authors, it.joinToString(", ")) },
        )
        return if (parts.isEmpty()) getString(R.string.every_paper) else parts.joinToString(" · ")
    }

    private fun renderPhone(rows: ViewGroup) {
        addSwitch(rows, R.string.notify, preferences.notify) { preferences.notify = it }
        val hours = Preferences.HOURS.map { resources.getQuantityString(R.plurals.every_hours, it, it) }
        val hour = Preferences.HOURS.indexOf(preferences.hoursBetweenChecks)
        addRow(rows, getString(R.string.check_every), hours[hour]) {
            choose(R.string.check_every, hours, hour) { i ->
                preferences.hoursBetweenChecks = Preferences.HOURS[i]
                CheckService.schedule(this, restart = true)
                render()
            }
        }
        addSwitch(rows, R.string.wifi_only, preferences.wifiOnly) {
            preferences.wifiOnly = it
            CheckService.schedule(this, restart = true)
        }
        val days = Preferences.DAYS.map { resources.getQuantityString(R.plurals.days, it, it) }
        val day = Preferences.DAYS.indexOf(preferences.daysKept)
        addRow(rows, getString(R.string.keep_days), days[day]) {
            choose(R.string.keep_days, days, day) { i ->
                preferences.daysKept = Preferences.DAYS[i]
                render()
            }
        }
    }

    private fun addRow(rows: ViewGroup, title: String, value: String?, onClick: () -> Unit): View {
        val row = layoutInflater.inflate(R.layout.row_setting, rows, false)
        row.findViewById<TextView>(R.id.title).text = title
        row.findViewById<TextView>(R.id.value).apply {
            text = value
            visibility = if (value == null) View.GONE else View.VISIBLE
        }
        // While something is being saved, another change could undo it.
        row.setOnClickListener { if (!busy) onClick() }
        rows.addView(row)
        return row
    }

    private fun addSwitch(rows: ViewGroup, title: Int, on: Boolean, onChange: (Boolean) -> Unit) {
        val row = layoutInflater.inflate(R.layout.row_switch, rows, false) as Switch
        row.setText(title)
        row.isChecked = on
        row.setOnCheckedChangeListener { _, checked -> onChange(checked) }
        rows.addView(row)
    }

    private fun choose(title: Int, choices: List<String>, chosen: Int, onChoice: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(choices.toTypedArray(), chosen) { dialog, i ->
                dialog.dismiss()
                if (i != chosen) onChoice(i)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private companion object {
        val SCHEDULES = linkedMapOf(
            "daily" to R.string.schedule_daily,
            "0 6 * * 1-5" to R.string.schedule_weekdays,
            "weekly" to R.string.schedule_weekly,
        )
    }
}
