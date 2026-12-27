package io.github.moseteyt.powercutalarm

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** Cuts the power of a real (emulated) phone and watches what the app does about it. */
@RunWith(AndroidJUnit4::class)
class PowerCutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val store = Store(context)
    private lateinit var activity: Activity

    @Before
    fun plugInAndForget() {
        shell("mkdir -p $SHOTS")
        shell("dumpsys battery set ac 1")
        shell("dumpsys battery set level 82")
        if (Build.VERSION.SDK_INT >= 33) shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        Texter.PERMISSIONS.forEach { shell("pm grant ${context.packageName} $it") }
        shell("dumpsys deviceidle whitelist +${context.packageName}")
        context.getSystemService(NotificationManager::class.java).cancelAll()
        store.prefs.edit().clear().commit()
        store.clearHistory()
    }

    @After
    fun tidyUp() {
        context.startForegroundService(WatchService.intent(context, WatchService.ACTION_STOP))
        shell("dumpsys battery reset")
        shell("svc wifi enable")
        if (::activity.isInitialized) instrumentation.runOnMainSync { activity.finish() }
        waitFor("the watch to stop") { !store.watching }
    }

    @Test
    fun alertsWhenThePowerGoesAndWhenItReturns() {
        store.delaySeconds = 0
        store.place = "Shop"
        store.numbers = "555 010 0199"
        open()
        click(R.id.toggle)
        waitFor("the watch to start") { store.watching && store.state.phase == Phase.MAINS }
        waitForText(R.id.status, R.string.status_mains)
        shot("mains")

        shell("dumpsys battery unplug")
        waitFor("the outage") { store.state.phase == Phase.OUTAGE }
        waitForText(R.id.status, R.string.status_outage)
        waitFor("the siren") { sirenPlaying() }
        waitFor("the alert") { notices().any { it.id == Notices.ID_ALERT } }
        // A phone without coverage tries again after a minute, so give it time for a second try.
        waitFor("an answer about the text message", seconds = 100) {
            store.textResult in setOf(TextResult.SENT, TextResult.FAILED) || store.sentAt.isEmpty()
        }
        if (Texter.canText(context)) {
            assertEquals("the text left the phone", TextResult.SENT, store.textResult)
            assertEquals("and only once", 1, store.sentAt.size)
        }
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.food_card).visibility)
        shot("outage")

        click(R.id.silence)
        waitFor("silence") { !sirenPlaying() }
        assertEquals("silencing is not the end of the outage", Phase.OUTAGE, store.state.phase)

        shell("dumpsys battery set ac 1")
        waitFor("power to be coming back") { store.state.phase == Phase.RETURNING }
        assertTrue("not announced yet", store.history().isEmpty())
        waitFor("power to be back", seconds = 60) { store.state.phase == Phase.MAINS }
        val outage = store.history().single()
        assertTrue(outage.alerted && outage.exactEnd)
        assertEquals(82, outage.batteryStart)
        waitForText(R.id.status, R.string.status_mains)
        shot("back")

        click(R.id.toggle)
        waitFor("the watch to stop") { !store.watching }
        waitForText(R.id.status, R.string.status_off)
    }

    @Test
    fun waitsForWifiToDropWhenAskedTo() {
        assumeTrue("this emulator has no Wi-Fi", onWifi())
        store.delaySeconds = 0
        store.requireWifiLoss = true
        open()
        click(R.id.toggle)
        waitFor("the watch to start") { store.state.phase == Phase.MAINS }
        Thread.sleep(2_000) // Time for the service to learn that there is Wi-Fi.

        shell("dumpsys battery unplug")
        waitForText(R.id.status, R.string.status_unplugged)
        Thread.sleep(3_000)
        assertEquals("still only suspicious", Phase.PENDING, store.state.phase)
        assertTrue(!sirenPlaying())

        shell("svc wifi disable")
        assumeTrue("this emulator did not turn its Wi-Fi off", becomes(seconds = 30) { !onWifi() })
        waitFor("the outage", seconds = 10) { store.state.phase == Phase.OUTAGE }
        assertTrue(store.state.wifiLost)
        waitFor("the siren") { sirenPlaying() }
    }

    @Test
    fun speaksSpanishDuringAPowerCut() {
        assumeTrue("Android can only change the language of one app since version 13", Build.VERSION.SDK_INT >= 33)
        val spanish = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale("es")) })
        shell("cmd locale set-app-locales ${context.packageName} --locales es-ES")
        try {
            store.delaySeconds = 0
            store.place = "Tienda"
            open()
            click(R.id.toggle)
            waitFor("the Spanish “there is power”") { text(R.id.status) == spanish.getString(R.string.status_mains) }
            shot("mains-es")
            shell("dumpsys battery unplug")
            waitFor("the Spanish “power cut”") { text(R.id.status) == spanish.getString(R.string.status_outage) }
            shot("outage-es")
        } finally {
            shell("cmd locale set-app-locales ${context.packageName} --locales en-US")
        }
    }

    @Test
    fun survivesTurningTheScreenAndKeepsTheSettings() {
        open()
        instrumentation.runOnMainSync {
            activity.findViewById<TextView>(R.id.numbers).text = "+44 7700 900 123\n112"
            activity.findViewById<TextView>(R.id.place).text = "Finca"
        }
        val note = context.getString(R.string.numbers_rejected, "112")
        waitFor("the warning about 112") { text(R.id.numbers_note) == note }
        instrumentation.runOnMainSync { activity.recreate() }
        instrumentation.waitForIdleSync()
        assertEquals("+44 7700 900 123\n112", store.numbers)
        assertEquals("Finca", store.place)
    }

    // ---- Tools ------------------------------------------------------------------------------

    private fun open() {
        activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }

    private fun click(id: Int) = instrumentation.runOnMainSync { activity.findViewById<View>(id).performClick() }

    private fun text(id: Int): String {
        var text = ""
        instrumentation.runOnMainSync { text = activity.findViewById<TextView>(id).text.toString() }
        return text
    }

    private fun waitForText(id: Int, expected: Int) {
        val wanted = context.getString(expected)
        waitFor("“$wanted” on screen") { text(id) == wanted }
    }

    private fun waitFor(what: String, seconds: Int = 20, condition: () -> Boolean) {
        if (becomes(seconds, condition)) return
        throw AssertionError(
            "Waited $seconds s for $what. State: ${store.state}, texts: ${store.textResult}, " +
                "on Wi-Fi: ${onWifi()}, coverage: ${shell("dumpsys telephony.registry").lines().firstOrNull { "mServiceState" in it }}",
        )
    }

    private fun becomes(seconds: Int, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + seconds * 1_000
        while (!condition()) {
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(100)
        }
        return true
    }

    private fun sirenPlaying() = context.getSystemService(AudioManager::class.java)
        .activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

    private fun notices() = context.getSystemService(NotificationManager::class.java).activeNotifications

    private fun onWifi(): Boolean {
        val c = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return c.allNetworks.any { c.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private fun shot(name: String) {
        Thread.sleep(8_000) // Until the notification that slides in from the top has gone.
        shell("screencap -p $SHOTS/$name.png")
    }

    private companion object {
        const val SHOTS = "/data/local/tmp/shots"
    }
}
