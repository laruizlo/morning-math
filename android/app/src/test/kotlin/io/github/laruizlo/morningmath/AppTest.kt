package io.github.laruizlo.morningmath

import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.view.View
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    /** Stands in for GitHub: file names and their text. The hash is made from the text. */
    private val files = sortedMapOf("2026-12-24.md" to DAY, "index.html" to "not a digest")
    private var requests = 0
    private val library = Library(app) { path ->
        requests++
        val hashes = files.mapValues { "sha${it.value.hashCode()}" }
        if ("/git/trees/" in path) {
            hashes.entries.joinToString(",", """{"tree":[""", "]}") { (name, sha) -> """{"path":"$name","sha":"$sha"}""" }
        } else {
            files.getValue(hashes.entries.single { it.value == path.substringAfterLast('/') }.key)
        }
    }

    private fun day(link: String) = DAY.replace("https://eprint.iacr.org/2026/3557", link)

    @Test
    fun firstSyncFillsTheLibraryWithoutAnnouncingIt() {
        assertTrue(library.sync().isEmpty())
        assertEquals(listOf(2), library.days().map { it.papers.size })
    }

    @Test
    fun laterSyncsReturnOnlyNewPapersAndDownloadOnlyWhatChanged() {
        library.sync()
        requests = 0
        assertTrue(library.sync().isEmpty())
        assertEquals(1, requests)

        files["2026-12-25.md"] = day("https://eprint.iacr.org/2026/4000")
        assertEquals(listOf("https://eprint.iacr.org/2026/4000"), library.sync().map { it.link })
        assertEquals(listOf(25, 24), library.days().map { it.date.dayOfMonth })

        // A second digest on the same day changes that day's file.
        files["2026-12-25.md"] = day("https://eprint.iacr.org/2026/4001")
        assertEquals(listOf("https://eprint.iacr.org/2026/4001"), library.sync().map { it.link })
        assertEquals(2, library.days().size)
    }

    @Test
    fun keepsTheCopyWhenOffline() {
        library.sync()
        val offline = Library(app) { throw IOException("offline") }
        try {
            offline.sync()
            fail("sync should report the failure")
        } catch (_: IOException) {
        }
        assertEquals(1, offline.days().size)
    }

    @Test
    fun keepsOnlyTheLatestDays() {
        for (i in 1..31) files["2027-01-%02d.md".format(i)] = day("https://eprint.iacr.org/2027/$i")
        library.sync()
        assertEquals(Preferences.MOST_DAYS, library.days().size)
        assertEquals("2027-01-31", library.days().first().date.toString())

        Preferences(app).daysKept = 7
        library.sync()
        assertEquals(7, library.days().size)
        Preferences(app).daysKept = 14
        assertTrue(library.sync().isEmpty()) // older days that come back aren't new
        assertEquals(14, library.days().size)
    }

    @Test
    fun savedPapersSurviveARestart() {
        library.sync()
        val (first, second) = library.days().single().papers
        library.setSaved(first, true)
        library.setSaved(second, true)
        assertEquals(listOf(second, first), Library(app).saved())
        library.setSaved(second, false)
        assertEquals(listOf(first), Library(app).saved())
    }

    @Test
    fun notifiesOnlyWithPermission() {
        library.sync()
        val papers = library.days().single().papers
        val manager = shadowOf(app.getSystemService(NotificationManager::class.java))
        CheckService.notifyAbout(app, papers)
        assertEquals(0, manager.size())
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        CheckService.notifyAbout(app, papers)
        val shown = manager.allNotifications.single()
        assertEquals("2 new papers", shown.extras.getString("android.title"))
    }

    @Test
    fun listsPapersFiltersThemAndOpensTheLink() {
        library.sync()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = activity.findViewById<ListView>(R.id.list)
        fun titles() = (0 until list.adapter.count).mapNotNull { (list.adapter.getItem(it) as? Row.Entry)?.paper?.source }
        waitUntil { titles().size == 2 }
        assertEquals(1, app.getSystemService(JobScheduler::class.java).allPendingJobs.size)

        val chips = activity.findViewById<android.view.ViewGroup>(R.id.sources)
        assertEquals(listOf("All", "arXiv", "ePrint"), (0 until 3).map { chips.getChildAt(it).findViewById<TextView>(R.id.label).text })
        chips.getChildAt(1).performClick()
        assertEquals(listOf("arXiv"), titles())

        val row = list.adapter.getView(1, null, list)
        row.findViewById<View>(R.id.star).performClick()
        row.performClick()
        assertEquals("https://arxiv.org/abs/2612.38191", shadowOf(activity).nextStartedActivity.dataString)
        activity.findViewById<View>(R.id.tab_saved).performClick()
        assertEquals(listOf("arXiv"), titles())
    }

    @Test
    fun searchesBothTabsUntilItIsClosed() {
        library.sync()
        library.setSaved(library.days().single().papers.first(), true) // the one from ePrint
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        var activity = controller.get()
        fun sources() = activity.findViewById<ListView>(R.id.list).adapter
            .let { list -> (0 until list.count).mapNotNull { (list.getItem(it) as? Row.Entry)?.paper?.source } }
        fun visible(id: Int) = activity.findViewById<View>(id).visibility == View.VISIBLE
        fun type(text: String) = activity.findViewById<EditText>(R.id.query).setText(text)
        waitUntil { sources().size == 2 }

        activity.findViewById<View>(R.id.search).performClick()
        assertTrue(visible(R.id.search_bar))
        type("enough")
        assertEquals(listOf("arXiv"), sources())
        activity.findViewById<View>(R.id.tab_saved).performClick()
        assertTrue(sources().isEmpty())
        assertEquals("No papers match your search.", activity.findViewById<TextView>(R.id.empty).text)
        type("perez")
        assertEquals(listOf("ePrint"), sources())

        // Turning the phone keeps the search.
        controller.recreate()
        activity = controller.get()
        assertTrue(visible(R.id.search_bar))
        assertEquals(listOf("ePrint"), sources())
        activity.findViewById<View>(R.id.tab_papers).performClick()
        waitUntil { sources() == listOf("ePrint") }

        activity.findViewById<View>(R.id.search_close).performClick()
        assertTrue(visible(R.id.title_bar))
        assertEquals(2, sources().size)
    }

    private fun waitUntil(condition: () -> Boolean) {
        repeat(200) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        fail("timed out")
    }
}
