package io.github.laruizlo.morningmath

import android.app.AlertDialog
import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    // Stands in for GitHub.
    @Volatile private var online = CONFIG
    private val messages = mutableListOf<String>()
    private val network = ConfigStore.network

    @Before
    fun fakeGitHub() {
        ConfigStore.network = { method, path, body, token ->
            assertEquals("repos/laruizlo/laruizlo.github.io/contents/.morning-math/config.yml", path)
            if (token != null && token != "good") throw GitHubException(401, path)
            if (method == "PUT") {
                val sent = JSONObject(body!!)
                if (token == null) throw GitHubException(404, path)
                if (sent.getString("sha") != "${online.hashCode()}") throw GitHubException(409, path)
                online = Base64.getDecoder().decode(sent.getString("content")).decodeToString()
                messages += sent.getString("message")
            }
            val lines = Base64.getMimeEncoder().encodeToString(online.encodeToByteArray())
            JSONObject().put("content", lines).put("sha", "${online.hashCode()}").toString()
        }
    }

    @After
    fun restoreNetwork() {
        ConfigStore.network = network
    }

    @Test
    fun changesTheLatestConfigAndKeepsOtherChanges() {
        val store = ConfigStore(app)
        store.token = "good"
        store.download()
        online = online.replace("cs.CR", "quant-ph") // from elsewhere
        store.update("Change it") { it.withSource(it.sources[0].copy(any = listOf("SNARK"))) }
        assertEquals(listOf("quant-ph"), DigestConfig(online).sources[1].subjects)
        assertEquals(online, ConfigStore(app).cached()!!.text)
        store.update("Change nothing") { it }
        assertEquals(listOf("Change it"), messages)
    }

    @Test
    fun anExpiredTokenStillShowsTheSettings() {
        val store = ConfigStore(app)
        store.token = "expired"
        assertEquals(3, store.download().sources.size)
    }

    @Test
    fun editsASourceAfterAskingForAccess() {
        ConfigStore(app).download()
        val controller = Robolectric.buildActivity(
            SourceActivity::class.java, Intent().putExtra(SourceActivity.NAME, "ePrint"),
        ).setup()
        val activity = controller.get()
        val any = activity.findViewById<EditText>(R.id.any)
        assertEquals("lattice\nFHE", any.text.toString())
        assertEquals(View.GONE, activity.findViewById<View>(R.id.subjects).visibility)
        any.setText("lattice\n SNARK, zk* \n\n")
        activity.findViewById<View>(R.id.save).performClick()

        val access = ShadowAlertDialog.getLatestDialog() as AlertDialog
        access.findViewById<View>(R.id.create).performClick()
        val link = shadowOf(activity).nextStartedActivity.data!!
        assertEquals("write", link.getQueryParameter("contents"))
        access.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertTrue(access.isShowing) // nothing was pasted
        access.findViewById<EditText>(R.id.token).setText("bad")
        access.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        waitUntil { ShadowAlertDialog.getLatestDialog() !== access }
        assertFalse(activity.isFinishing)
        assertEquals(CONFIG, online)

        (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val again = ShadowAlertDialog.getLatestDialog() as AlertDialog
        again.findViewById<EditText>(R.id.token).setText(" good\n")
        again.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        waitUntil { activity.isFinishing }
        assertEquals(listOf("lattice", "SNARK", "zk*"), DigestConfig(online).sources[0].any)
        assertEquals(1, messages.size)
    }

    @Test
    fun asksBeforeDiscardingChanges() {
        ConfigStore(app).download()
        val activity = Robolectric.buildActivity(
            SourceActivity::class.java, Intent().putExtra(SourceActivity.NAME, "arXiv"),
        ).setup().get()
        activity.findViewById<EditText>(R.id.subjects).setText("not a category")
        activity.findViewById<View>(R.id.save).performClick()
        assertTrue(activity.findViewById<EditText>(R.id.subjects).error != null)
        activity.findViewById<View>(R.id.back).performClick()
        assertFalse(activity.isFinishing)
        (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.isFinishing)
        assertEquals(CONFIG, online)
    }

    @Test
    fun showsAndChangesSettings() {
        ConfigStore(app).token = "good"
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val digest = activity.findViewById<ViewGroup>(R.id.digest_rows)
        fun titles() = (0 until digest.childCount).map { digest.getChildAt(it).findViewById<TextView>(R.id.title).text.toString() }
        waitUntil { activity.findViewById<View>(R.id.progress).visibility == View.GONE }
        assertEquals(listOf("ePrint", "arXiv", "Hexagon", "Digest days", "GitHub access"), titles())
        assertEquals("lattice, FHE · not: survey", digest.getChildAt(0).findViewById<TextView>(R.id.value).text)

        digest.getChildAt(3).performClick()
        pick(1)
        waitUntil { messages.size == 1 && activity.findViewById<View>(R.id.progress).visibility == View.GONE }
        assertEquals("0 6 * * 1-5", DigestConfig(online).schedule)

        digest.getChildAt(1).performClick()
        assertEquals("arXiv", shadowOf(activity).nextStartedActivity.getStringExtra(SourceActivity.NAME))

        val phone = activity.findViewById<ViewGroup>(R.id.phone_rows)
        (phone.getChildAt(0) as Switch).performClick()
        phone.getChildAt(1).performClick()
        pick(3)
        (phone.getChildAt(2) as Switch).performClick()
        val preferences = Preferences(app)
        assertFalse(preferences.notify)
        val job = app.getSystemService(JobScheduler::class.java).allPendingJobs.single()
        assertEquals(12 * 3_600_000L, job.intervalMillis)
        @Suppress("DEPRECATION")
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, job.networkType)
    }

    @Test
    fun addsASource() {
        online = DigestConfig(CONFIG).minus("Hexagon").text
        val store = ConfigStore(app)
        store.token = "good"
        store.download()
        val activity = Robolectric.buildActivity(
            SourceActivity::class.java, Intent().putExtra(SourceActivity.NEW, "hexagon"),
        ).setup().get()
        assertEquals("lattice\nFHE", activity.findViewById<EditText>(R.id.any).text.toString())
        activity.findViewById<View>(R.id.save).performClick()
        waitUntil { activity.isFinishing }
        assertEquals(listOf("all"), DigestConfig(online).sources[2].subjects)
    }

    @Test
    fun theTokenIsNotBackedUp() {
        val store = ConfigStore(app)
        assertNull(store.token)
        store.token = "good"
        assertTrue(app.noBackupFilesDir.walk().any { it.isFile && it.readText() == "good" })
        assertFalse(app.filesDir.walk().any { it.isFile && it.readText() == "good" })
    }

    private fun pick(position: Int) {
        val list: ListView = (ShadowAlertDialog.getLatestDialog() as AlertDialog).listView
        shadowOf(list).performItemClick(position)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitUntil(condition: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        fail("timed out")
    }
}
