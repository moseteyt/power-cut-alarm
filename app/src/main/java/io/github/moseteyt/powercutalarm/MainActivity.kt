package io.github.moseteyt.powercutalarm

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.IOException

class MainActivity : Activity(), SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var store: Store
    private lateinit var notices: Notices
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            showStatus()
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        notices = Notices(this)
        setContentView(R.layout.activity_main)

        find<Button>(R.id.toggle).setOnClickListener { if (store.watching) stopWatching() else startWatching() }
        find<Button>(R.id.silence).setOnClickListener { ask(WatchService.ACTION_SILENCE) }
        find<Button>(R.id.test).setOnClickListener { askForPermissions(REQUEST_TEST) }
        find<Button>(R.id.food_source).setOnClickListener { browse(getString(R.string.food_url)) }
        find<Button>(R.id.save_csv).setOnClickListener { chooseFile() }
        find<Button>(R.id.clear).setOnClickListener { confirmClear() }
        setUpSettings()
    }

    override fun onResume() {
        super.onResume()
        store.prefs.registerOnSharedPreferenceChangeListener(this)
        // If the system killed the watch (some brands do), opening the app brings it back.
        if (store.watching) ask("resume")
        showChecks()
        showHistory()
        tick.run()
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        store.prefs.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        when (key) {
            "history_version" -> showHistory()
            "numbers", "watching", "text_result" -> showChecks()
        }
        showStatus()
    }

    // ---- Watching -------------------------------------------------------------------------

    private fun startWatching() = askForPermissions(REQUEST_START)

    private fun stopWatching() {
        // An open outage would be closed by this, so make sure it is not a slip of the finger.
        if (store.state.phase != Phase.OUTAGE) return ask(WatchService.ACTION_STOP)
        AlertDialog.Builder(this)
            .setMessage(R.string.stop_during_outage)
            .setPositiveButton(R.string.stop) { _, _ -> ask(WatchService.ACTION_STOP) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun ask(action: String) {
        startForegroundService(WatchService.intent(this, action))
    }

    /** Asks only for what the chosen settings need, then goes on whatever the answer is. */
    private fun askForPermissions(request: Int) {
        val missing = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (PhoneNumbers.parse(store.numbers).valid.isNotEmpty() && Texter.canText(this@MainActivity)) add(Manifest.permission.SEND_SMS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) proceed(request) else requestPermissions(missing.toTypedArray(), request)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val textsRefused = permissions.indices.any {
            permissions[it] == Manifest.permission.SEND_SMS && grantResults.getOrNull(it) != PackageManager.PERMISSION_GRANTED
        }
        // From Android 15, apps installed outside a store need one more step to send texts.
        if (textsRefused && !shouldShowRequestPermissionRationale(Manifest.permission.SEND_SMS)) explainTexts()
        proceed(requestCode)
    }

    private fun proceed(request: Int) {
        when (request) {
            REQUEST_START -> ask(WatchService.ACTION_START)
            REQUEST_TEST -> ask(WatchService.ACTION_TEST)
        }
        showChecks()
    }

    private fun explainTexts() {
        AlertDialog.Builder(this)
            .setTitle(R.string.texts_blocked_title)
            .setMessage(R.string.texts_blocked)
            .setPositiveButton(R.string.open_settings) { _, _ -> openAppSettings() }
            .setNegativeButton(R.string.not_now, null)
            .show()
    }

    // ---- What the screen shows --------------------------------------------------------------

    private fun showStatus() {
        val state = store.state
        val watching = store.watching
        val now = System.currentTimeMillis()
        val card = find<View>(R.id.status_card)
        val background = when {
            !watching || state.phase == Phase.WAITING -> R.drawable.card_off
            state.phase == Phase.MAINS -> R.drawable.card_ok
            else -> R.drawable.card_alert
        }
        if (card.tag != background) {
            card.tag = background
            card.setBackgroundResource(background)
        }
        setText(R.id.status, if (watching) notices.title(state, store.rules) else getString(R.string.status_off))
        setText(
            R.id.detail,
            when {
                !watching -> getString(R.string.detail_off)
                state.phase == Phase.WAITING -> getString(R.string.detail_waiting)
                state.phase == Phase.MAINS -> getString(R.string.detail_mains)
                state.phase == Phase.PENDING && state.looksUnplugged(store.rules) -> getString(R.string.detail_unplugged)
                state.phase == Phase.RETURNING -> getString(R.string.detail_returning)
                else -> getString(R.string.detail_outage, notices.moment(state.lostAt), formatLength(now - state.lostAt))
            },
        )
        setText(R.id.toggle, getString(if (watching) R.string.stop else R.string.start))
        val inOutage = watching && state.phase == Phase.OUTAGE
        show(R.id.silence, inOutage && store.sound != Sound.NONE)
        show(R.id.food_card, inOutage)
        if (inOutage) {
            setText(R.id.food_fridge, foodLine(R.string.food_fridge, state.lostAt + Food.FRIDGE_MS, now))
            setText(R.id.food_half, foodLine(R.string.food_half, state.lostAt + Food.HALF_FREEZER_MS, now))
            setText(R.id.food_full, foodLine(R.string.food_full, state.lostAt + Food.FULL_FREEZER_MS, now))
        }
        showTextResult()
    }

    private fun foodLine(label: Int, until: Long, now: Long): String = getString(
        label,
        if (now < until) getString(R.string.food_until, notices.moment(until)) else getString(R.string.food_passed, notices.moment(until)),
    )

    private fun showTextResult() {
        val at = store.textResultAt
        val line = when (store.textResult) {
            TextResult.NONE -> null
            TextResult.SENDING -> getString(R.string.text_sending)
            TextResult.SENT -> getString(R.string.text_sent, notices.moment(at))
            TextResult.FAILED -> getString(R.string.text_failed, notices.moment(at))
            TextResult.NOT_ALLOWED -> getString(R.string.text_not_allowed, notices.moment(at))
            TextResult.CAPPED -> getString(R.string.text_capped, SmsBudget.PER_DAY)
        }
        show(R.id.text_result, line != null)
        if (line != null) setText(R.id.text_result, line)
    }

    /** Everything that could make the alarm fail silently, each with a button that fixes it. */
    private fun showChecks() {
        val list = find<LinearLayout>(R.id.checks)
        list.removeAllViews()
        fun problem(text: Int, fix: () -> Unit) {
            val row = layoutInflater.inflate(R.layout.item_check, list, false)
            row.findViewById<TextView>(R.id.check_text).setText(text)
            row.findViewById<Button>(R.id.check_fix).setOnClickListener { fix() }
            list.addView(row)
        }
        val parsed = PhoneNumbers.parse(store.numbers)
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            problem(R.string.check_notifications) {
                if (Build.VERSION.SDK_INT >= 33 && shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_FIX)
                } else {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                }
            }
        }
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            problem(R.string.check_battery) { allowInBackground() }
        }
        if (parsed.valid.isNotEmpty() && Texter.canText(this) && !Texter.allowed(this)) {
            problem(R.string.check_texts) { requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQUEST_FIX) }
        }
        show(R.id.checks_card, list.childCount > 0)

        val note = when {
            !Texter.canText(this) -> getString(R.string.no_telephony)
            parsed.rejected.isNotEmpty() -> getString(R.string.numbers_rejected, parsed.rejected.joinToString(", "))
            else -> getString(R.string.numbers_help)
        }
        setText(R.id.numbers_note, note)
    }

    private fun allowInBackground() {
        // Watching the charger day and night is the whole purpose of the app, hence the direct request.
        @android.annotation.SuppressLint("BatteryLife")
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        if (!open(direct) && !open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) openAppSettings()
    }

    private fun showHistory() {
        val list = find<LinearLayout>(R.id.history)
        list.removeAllViews()
        val all = store.history()
        for (o in all.asReversed().take(HISTORY_SHOWN)) {
            val row = layoutInflater.inflate(R.layout.item_outage, list, false)
            val length = o.end?.let { formatLength(o.lengthAt(it)) } ?: "?"
            row.findViewById<TextView>(R.id.outage_when).text = notices.moment(o.start)
            row.findViewById<TextView>(R.id.outage_length).text =
                if (o.exactEnd) length else getString(R.string.at_most, length)
            row.findViewById<TextView>(R.id.outage_note).text = listOfNotNull(
                getString(
                    when (o.wifi) {
                        Wifi.LOST -> R.string.wifi_lost
                        Wifi.STAYED -> R.string.wifi_stayed
                        Wifi.UNKNOWN -> R.string.wifi_unknown
                    },
                ),
                if (o.batteryStart >= 0 && o.batteryEnd >= 0) getString(R.string.battery_range, o.batteryStart, o.batteryEnd) else null,
                if (o.alerted) null else getString(R.string.no_alert),
            ).joinToString(" · ")
            list.addView(row)
        }
        show(R.id.history_empty, all.isEmpty())
        show(R.id.history_buttons, all.isNotEmpty())
    }

    // ---- Settings -----------------------------------------------------------------------------

    private fun setUpSettings() {
        val delays = resources.getIntArray(R.array.delay_seconds)
        choice(R.id.delay, R.array.delay_names, delays.indexOf(store.delaySeconds).coerceAtLeast(0)) { store.delaySeconds = delays[it] }
        choice(R.id.sound, R.array.sound_names, store.sound.ordinal) { store.sound = Sound.entries[it] }
        toggle(R.id.wifi, store.requireWifiLoss) { store.requireWifiLoss = it }
        toggle(R.id.tell_back, store.tellBack) { store.tellBack = it }
        text(R.id.place, store.place) { store.place = it }
        text(R.id.numbers, store.numbers) { store.numbers = it }
    }

    private fun choice(id: Int, names: Int, selected: Int, save: (Int) -> Unit) {
        val spinner = find<Spinner>(id)
        spinner.adapter = ArrayAdapter.createFromResource(this, names, android.R.layout.simple_spinner_item)
            .apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        spinner.setSelection(selected)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = save(position)
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun toggle(id: Int, on: Boolean, save: (Boolean) -> Unit) {
        val switch = find<Switch>(id)
        switch.isChecked = on
        switch.setOnCheckedChangeListener { _, value -> save(value) }
    }

    private fun text(id: Int, value: String, save: (String) -> Unit) {
        val field = find<EditText>(id)
        field.setText(value)
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) = save(s.toString())
        })
    }

    // ---- History file ---------------------------------------------------------------------------

    private fun chooseFile() {
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_TITLE, getString(R.string.csv_name))
        try {
            startActivityForResult(pick, REQUEST_SAVE)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.no_app)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (requestCode != REQUEST_SAVE || resultCode != RESULT_OK || uri == null) return
        val saved = try {
            // "wt" empties the file first when an existing one was chosen.
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(store.csv().toByteArray()) } != null
        } catch (_: IOException) {
            false
        }
        toast(if (saved) R.string.saved else R.string.not_saved)
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setMessage(R.string.clear_question)
            .setPositiveButton(R.string.clear) { _, _ -> store.clearHistory() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- Small helpers ---------------------------------------------------------------------------

    private fun <T : View> find(id: Int): T = findViewById(id)

    private fun show(id: Int, visible: Boolean) {
        find<View>(id).visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** Leaves the view alone when nothing changed, so screen readers do not repeat it every second. */
    private fun setText(id: Int, text: String) {
        val view = find<TextView>(id)
        if (view.text.toString() != text) view.text = text
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: RuntimeException) {
        false
    }

    private fun openAppSettings() =
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    private fun browse(url: String) {
        if (!open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) toast(R.string.no_app)
    }

    private companion object {
        const val REQUEST_START = 1
        const val REQUEST_TEST = 2
        const val REQUEST_FIX = 3
        const val REQUEST_SAVE = 4
        const val HISTORY_SHOWN = 50
    }
}
