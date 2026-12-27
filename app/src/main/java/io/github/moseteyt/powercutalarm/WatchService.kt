package io.github.moseteyt.powercutalarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/** Stays awake to the charger. All the decisions are in Rules.kt; this only carries them out. */
class WatchService : Service() {
    private lateinit var store: Store
    private lateinit var notices: Notices
    private lateinit var siren: Siren
    private lateinit var awake: PowerManager.WakeLock
    private val handler = Handler(Looper.getMainLooper())
    private val check = Runnable { dispatch(Event.Check(now(), battery().level)) }
    private val hush = Runnable { silence() }
    private val endTest = Runnable { finishTest() }
    private val wifiNetworks = mutableSetOf<Network>()
    private var wifiLostAt = 0L

    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!store.watching) return
            when (intent.action) {
                Intent.ACTION_POWER_DISCONNECTED -> powerLost()
                Intent.ACTION_POWER_CONNECTED -> dispatch(Event.PowerBack(now(), battery().level))
                Intent.ACTION_BATTERY_LOW -> dispatch(Event.Check(now(), battery().level))
            }
        }
    }

    private val wifi = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            wifiNetworks += network
        }

        override fun onLost(network: Network) {
            wifiNetworks -= network
            if (wifiNetworks.isEmpty()) {
                wifiLostAt = now()
                if (store.watching) dispatch(Event.WifiLost(wifiLostAt))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        notices = Notices(this)
        siren = Siren(this)
        awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PowerCutAlarm:watch")
            .apply { setReferenceCounted(false) }
        registerReceiver(
            power,
            IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_LOW)
            },
        )
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
            wifi,
            handler,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        enterForeground()
        when (intent?.action) {
            ACTION_STOP -> return stopWatching()
            ACTION_SILENCE -> silence()
            ACTION_TEST -> runTest()
            ACTION_CHECK -> check.run()
            ACTION_RETRY -> retryLater(intent)
            else -> {
                if (intent?.action == ACTION_START && !store.watching) {
                    store.state = State()
                    store.watching = true
                }
                if (!store.watching) return leave()
                val b = battery()
                carryOut(resume(store.state, b.plugged, b.level, wifiNearby(), now(), store.rules))
            }
        }
        return START_STICKY
    }

    private fun powerLost() {
        dispatch(Event.PowerLost(now(), battery().level, wifiNearby()))
        // The router may have died a moment before the phone noticed the charger.
        if (wifiNetworks.isEmpty()) dispatch(Event.WifiLost(now()))
    }

    private fun wifiNearby() = wifiNetworks.isNotEmpty() || now() - wifiLostAt < 60_000

    private fun dispatch(event: Event) = carryOut(step(store.state, event, store.rules))

    private fun carryOut(step: Step) {
        store.state = step.state
        step.effects.forEach(::perform)
        notices.watching(store.state, store.rules, siren.playing)
    }

    private fun perform(effect: Effect) {
        when (effect) {
            is Effect.CheckAt -> checkAt(effect.at)
            is Effect.Record -> store.record(effect.outage)
            is Effect.StartSound -> if (store.sound != Sound.NONE) {
                stayAwake(SOUND_LIMIT_MS)
                siren.start(loud = store.sound == Sound.LOUD)
                handler.removeCallbacks(hush)
                handler.postDelayed(hush, SOUND_LIMIT_MS)
            }
            is Effect.StopSound -> silence()
            is Effect.Tell -> {
                val now = now()
                notices.tell(effect.message, effect.outage, now)
                if (effect.message != Message.BACK || store.tellBack) {
                    Texter.tellAll(this, store, notices.text(effect.message, effect.outage, store.place, battery().level, now), now)
                }
            }
        }
    }

    /**
     * Short waits keep the processor on, so they are exact. Long ones let the phone sleep and save
     * the battery that is keeping it alive; the system may then be some minutes late.
     */
    private fun checkAt(at: Long) {
        val wait = (at - now()).coerceAtLeast(0)
        handler.removeCallbacks(check)
        if (wait <= SHORT_WAIT_MS) {
            stayAwake(wait + 5_000)
            handler.postDelayed(check, wait)
        } else {
            getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                at,
                PendingIntent.getService(this, 0, intent(this, ACTION_CHECK), PendingIntent.FLAG_IMMUTABLE),
            )
        }
    }

    private var awakeUntil = 0L

    private fun stayAwake(ms: Long) {
        // Not the wall clock: somebody may change that.
        val now = SystemClock.elapsedRealtime()
        awakeUntil = maxOf(awakeUntil, now + ms)
        awake.acquire(awakeUntil - now)
    }

    private fun silence() {
        handler.removeCallbacks(hush)
        siren.stop()
        if (store.watching) notices.watching(store.state, store.rules, false)
    }

    private fun retryLater(report: Intent) {
        val number = report.getStringExtra(Texter.EXTRA_NUMBER) ?: return
        val text = report.getStringExtra(Texter.EXTRA_TEXT) ?: return
        val attempt = report.getIntExtra(Texter.EXTRA_TRY, 1)
        val wait = attempt * 60_000L
        stayAwake(wait + 10_000)
        handler.postDelayed({ Texter.send(this, number, text, attempt + 1) }, wait)
    }

    private fun runTest() {
        stayAwake(TEST_MS + 5_000)
        if (store.sound != Sound.NONE) siren.start(loud = store.sound == Sound.LOUD)
        notices.test()
        Texter.tellAll(this, store, notices.testText(store.place), now())
        handler.removeCallbacks(endTest)
        handler.postDelayed(endTest, TEST_MS)
    }

    private fun finishTest() {
        if (store.state.phase != Phase.OUTAGE) siren.stop()
        if (!store.watching) leave()
    }

    private fun stopWatching(): Int {
        if (store.watching) {
            val end = stop(store.state, now(), battery().level)
            store.watching = false
            store.state = end.state
            end.effects.filterIsInstance<Effect.Record>().forEach(::perform)
        }
        return leave()
    }

    private fun leave(): Int {
        siren.stop()
        handler.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        siren.stop()
        unregisterReceiver(power)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifi)
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun enterForeground() {
        val notice = notices.build(store.state, store.rules, siren.playing)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notices.ID_WATCH, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notices.ID_WATCH, notice)
        }
    }

    private fun battery() = readBattery(this)

    private fun now() = System.currentTimeMillis()

    data class Battery(val plugged: Boolean, val level: Int)

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_SILENCE = "silence"
        const val ACTION_TEST = "test"
        const val ACTION_CHECK = "check"
        const val ACTION_RETRY = "retry"
        const val TEST_MS = 5_000L
        private const val SHORT_WAIT_MS = 11 * 60_000L

        /** After ten minutes whoever could hear it has heard it; save the battery. */
        private const val SOUND_LIMIT_MS = 10 * 60_000L

        fun intent(context: Context, action: String): Intent =
            Intent(context, WatchService::class.java).setAction(action)

        fun readBattery(context: Context): Battery {
            val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return Battery(plugged = false, level = UNKNOWN_BATTERY)
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            return Battery(
                plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                level = if (level >= 0 && scale > 0) level * 100 / scale else UNKNOWN_BATTERY,
            )
        }

        /** A message did not leave the phone: have the service try again, or admit the failure. */
        fun retryText(context: Context, report: Intent) {
            val store = Store(context)
            val again = store.watching && report.getIntExtra(Texter.EXTRA_TRY, 1) < Texter.MAX_TRIES
            val asked = again && try {
                context.startService(intent(context, ACTION_RETRY).putExtras(report)) != null
            } catch (_: IllegalStateException) {
                false
            }
            if (!asked) store.setTextResult(TextResult.FAILED, System.currentTimeMillis())
        }
    }
}

/** Goes back to watching after a reboot or an update of the app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val expected = intent.action in setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
        if (expected && Store(context).watching) {
            context.startForegroundService(WatchService.intent(context, "resume"))
        }
    }
}
