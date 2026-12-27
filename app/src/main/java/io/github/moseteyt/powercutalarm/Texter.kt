package io.github.moseteyt.powercutalarm

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager

/** Sends text messages and keeps an eye on whether they really left the phone. */
object Texter {
    const val MAX_TRIES = 5
    const val EXTRA_NUMBER = "number"
    const val EXTRA_TEXT = "text"
    const val EXTRA_TRY = "try"

    /** Because of a bug, Android 8 refuses to send a text without the phone permission too. */
    val PERMISSIONS: List<String> =
        if (Build.VERSION.SDK_INT <= 27) {
            listOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE)
        } else {
            listOf(Manifest.permission.SEND_SMS)
        }

    fun allowed(context: Context): Boolean =
        PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun canText(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    /** One message to everybody on the list, within the daily cap. */
    fun tellAll(context: Context, store: Store, text: String, now: Long) {
        val numbers = PhoneNumbers.parse(store.numbers).valid
        if (numbers.isEmpty()) return
        when {
            !allowed(context) -> store.setTextResult(TextResult.NOT_ALLOWED, now)
            !SmsBudget.allows(store.sentAt, now) -> store.setTextResult(TextResult.CAPPED, now)
            else -> {
                store.sentAt = SmsBudget.recent(store.sentAt, now) + now
                store.setTextResult(TextResult.SENDING, now)
                numbers.forEach { send(context, it, Gsm.simplify(text), 1) }
            }
        }
    }

    fun send(context: Context, number: String, text: String, attempt: Int) {
        val report = Intent(context, TextReportReceiver::class.java)
            // The address makes each pending intent different, so that none replaces another.
            .setData(Uri.fromParts("sms", "$number#$attempt", System.nanoTime().toString()))
            .putExtra(EXTRA_NUMBER, number)
            .putExtra(EXTRA_TEXT, text)
            .putExtra(EXTRA_TRY, attempt)
        val sent = PendingIntent.getBroadcast(
            context, 0, report, PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
        )
        try {
            val sms = manager(context)
            val parts = sms.divideMessage(text)
            // Only the first part reports back: if one part cannot leave the phone, neither can the rest.
            val reports = ArrayList<PendingIntent?>().apply { add(sent); repeat(parts.size - 1) { add(null) } }
            sms.sendMultipartTextMessage(number, null, parts, reports, null)
        } catch (_: RuntimeException) {
            // No SIM, texting disabled by the owner… Same treatment as a message that could not be sent.
            WatchService.retryText(context, report)
        }
    }

    @Suppress("DEPRECATION")
    private fun manager(context: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
}

/** The phone says whether a message was sent. */
class TextReportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (resultCode == Activity.RESULT_OK) {
            Store(context).setTextResult(TextResult.SENT, System.currentTimeMillis())
        } else {
            WatchService.retryText(context, intent)
        }
    }
}
