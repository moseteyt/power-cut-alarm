package io.github.moseteyt.powercutalarm

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.time.ZoneId

enum class Sound { LOUD, NORMAL, NONE }

enum class TextResult { NONE, SENDING, SENT, FAILED, NOT_ALLOWED, CAPPED }

/**
 * Settings, the state of the watch and the history. Everything lives in device-protected storage so
 * that the watch can resume after a reboot even before anyone unlocks the phone.
 */
class Store(context: Context) {
    private val storage = context.createDeviceProtectedStorageContext()
    val prefs: SharedPreferences = storage.getSharedPreferences("watch", Context.MODE_PRIVATE)
    private val file = AtomicFile(File(storage.filesDir, "outages.csv"))

    var watching: Boolean
        get() = prefs.getBoolean("watching", false)
        set(value) = prefs.edit().putBoolean("watching", value).apply()

    var place: String
        get() = prefs.getString("place", "").orEmpty()
        set(value) = prefs.edit().putString("place", value.trim().take(40)).apply()

    var delaySeconds: Int
        get() = prefs.getInt("delay", 60)
        set(value) = prefs.edit().putInt("delay", value).apply()

    var sound: Sound
        get() = Sound.entries.getOrElse(prefs.getInt("sound", 0)) { Sound.LOUD }
        set(value) = prefs.edit().putInt("sound", value.ordinal).apply()

    var requireWifiLoss: Boolean
        get() = prefs.getBoolean("wifi", false)
        set(value) = prefs.edit().putBoolean("wifi", value).apply()

    var numbers: String
        get() = prefs.getString("numbers", "").orEmpty()
        set(value) = prefs.edit().putString("numbers", value).apply()

    var tellBack: Boolean
        get() = prefs.getBoolean("tell_back", true)
        set(value) = prefs.edit().putBoolean("tell_back", value).apply()

    val rules: Rules get() = Rules(delayMs = delaySeconds * 1000L, requireWifiLoss = requireWifiLoss)

    /** When automatic texts were sent, for the daily cap. */
    var sentAt: List<Long>
        get() = prefs.getString("sent", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
        set(value) = prefs.edit().putString("sent", value.joinToString(",")).apply()

    val textResult: TextResult
        get() = TextResult.entries.getOrElse(prefs.getInt("text_result", 0)) { TextResult.NONE }
    val textResultAt: Long get() = prefs.getLong("text_at", 0)

    fun setTextResult(result: TextResult, at: Long) =
        prefs.edit().putInt("text_result", result.ordinal).putLong("text_at", at).apply()

    var state: State
        get() = State(
            phase = Phase.entries.getOrElse(prefs.getInt("s_phase", 0)) { Phase.WAITING },
            lostAt = prefs.getLong("s_lost", 0),
            returnedAt = prefs.getLong("s_back", 0),
            returnedExactly = prefs.getBoolean("s_exact", true),
            batteryAtStart = prefs.getInt("s_bat0", UNKNOWN_BATTERY),
            batteryAtReturn = prefs.getInt("s_bat1", UNKNOWN_BATTERY),
            hadWifi = prefs.getBoolean("s_had_wifi", false),
            wifiLost = prefs.getBoolean("s_wifi_lost", false),
            lowBatteryTold = prefs.getBoolean("s_low", false),
        )
        // commit(), not apply(): during a power cut the phone may die at any moment.
        set(value) {
            prefs.edit()
                .putInt("s_phase", value.phase.ordinal)
                .putLong("s_lost", value.lostAt)
                .putLong("s_back", value.returnedAt)
                .putBoolean("s_exact", value.returnedExactly)
                .putInt("s_bat0", value.batteryAtStart)
                .putInt("s_bat1", value.batteryAtReturn)
                .putBoolean("s_had_wifi", value.hadWifi)
                .putBoolean("s_wifi_lost", value.wifiLost)
                .putBoolean("s_low", value.lowBatteryTold)
                .commit()
        }

    fun history(): List<Outage> = try {
        History.decode(file.readFully().toString(Charsets.UTF_8))
    } catch (_: IOException) {
        emptyList()
    }

    fun record(outage: Outage) = write((history() + outage).takeLast(MAX_HISTORY))

    fun clearHistory() = write(emptyList())

    fun csv(): String = History.encode(history(), ZoneId.systemDefault())

    private fun write(outages: List<Outage>) {
        val out = file.startWrite()
        try {
            out.write(History.encode(outages, ZoneId.systemDefault()).toByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
        }
        // Lets the open screen know that there is something new to show.
        prefs.edit().putInt("history_version", prefs.getInt("history_version", 0) + 1).apply()
    }

    private companion object {
        const val MAX_HISTORY = 2_000
    }
}
