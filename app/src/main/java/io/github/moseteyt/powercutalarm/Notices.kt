package io.github.moseteyt.powercutalarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils

/** Every sentence the app says outside its own screen: notifications and text messages. */
class Notices(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(WATCH, context.getString(R.string.channel_watch), NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) },
                NotificationChannel(ALERT, context.getString(R.string.channel_alert), NotificationManager.IMPORTANCE_HIGH)
                    .apply {
                        enableVibration(true)
                        vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 800)
                        setSound(null, null) // The siren has its own sound and volume.
                    },
            ),
        )
    }

    fun watching(state: State, rules: Rules, ringing: Boolean) =
        manager.notify(ID_WATCH, build(state, rules, ringing))

    fun build(state: State, rules: Rules, ringing: Boolean): Notification {
        val builder = Notification.Builder(context, WATCH)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(title(state, rules))
            .setContentIntent(open())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
        if (state.phase == Phase.OUTAGE) builder.setContentText(context.getString(R.string.since, moment(state.lostAt)))
        if (ringing) builder.addAction(silence())
        return builder.build()
    }

    fun title(state: State, rules: Rules): String = context.getString(
        when (state.phase) {
            Phase.WAITING -> R.string.status_waiting
            Phase.MAINS -> R.string.status_mains
            Phase.PENDING -> if (state.looksUnplugged(rules)) R.string.status_unplugged else R.string.status_pending
            Phase.OUTAGE -> R.string.status_outage
            Phase.RETURNING -> R.string.status_returning
        },
    )

    fun tell(message: Message, outage: Outage, now: Long) {
        val builder = Notification.Builder(context, ALERT)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentIntent(open())
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
        when (message) {
            Message.CUT -> builder.setContentTitle(context.getString(R.string.status_outage))
                .setContentText(context.getString(R.string.since, moment(outage.start)))
                .addAction(silence())
            Message.BACK -> {
                val length = context.getString(R.string.it_lasted, formatLength(outage.lengthAt(now)))
                val food = if (outage.lengthAt(now) > Food.FRIDGE_MS) " " + context.getString(R.string.check_fridge) else ""
                builder.setContentTitle(context.getString(R.string.power_is_back))
                    .setStyle(Notification.BigTextStyle().bigText(length + food))
                    .setContentText(length + food)
            }
            Message.LOW_BATTERY -> return // Whoever is next to the phone sees its own battery warning.
        }
        manager.notify(ID_ALERT, builder.build())
    }

    fun test() = manager.notify(
        ID_ALERT,
        Notification.Builder(context, ALERT)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(context.getString(R.string.test_title))
            .setContentText(context.getString(R.string.test_text))
            .setContentIntent(open())
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .build(),
    )

    /** The text message. [place] is what the user calls the spot where the phone is. */
    fun text(message: Message, outage: Outage, place: String, battery: Int, now: Long): String {
        val where = place.ifBlank { context.getString(R.string.place_default) }
        val level = if (battery < 0) "?" else battery.toString()
        return when (message) {
            Message.CUT -> context.getString(R.string.sms_cut, where, moment(outage.start), level) +
                if (outage.wifi == Wifi.STAYED) " " + context.getString(R.string.sms_wifi_on) else ""
            Message.BACK -> context.getString(
                if (outage.exactEnd) R.string.sms_back else R.string.sms_back_unsure,
                where,
                formatLength(outage.lengthAt(now)),
            )
            Message.LOW_BATTERY ->
                context.getString(R.string.sms_low, where, formatLength(outage.lengthAt(now)), level)
        }
    }

    fun testText(place: String): String =
        context.getString(R.string.sms_test, place.ifBlank { context.getString(R.string.place_default) })

    /** "14:03" today, "Sat 26 Dec, 14:03" any other day. */
    fun moment(at: Long): String = DateUtils.formatDateTime(
        context,
        at,
        if (DateUtils.isToday(at)) DateUtils.FORMAT_SHOW_TIME
        else DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL,
    )

    private fun open() = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun silence() = Notification.Action.Builder(
        null,
        context.getString(R.string.stop_sound),
        PendingIntent.getService(context, 1, WatchService.intent(context, WatchService.ACTION_SILENCE), PendingIntent.FLAG_IMMUTABLE),
    ).build()

    companion object {
        const val WATCH = "watch"
        const val ALERT = "alert"
        const val ID_WATCH = 1
        const val ID_ALERT = 2
    }
}
