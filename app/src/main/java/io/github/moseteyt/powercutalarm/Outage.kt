package io.github.moseteyt.powercutalarm

import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

enum class Wifi {
    /** Dropped too: almost certainly a real power cut. */
    LOST,

    /** Stayed on: maybe the phone was only unplugged, or the router has its own battery. */
    STAYED,

    /** There was no Wi-Fi to compare with. */
    UNKNOWN,
}

data class Outage(
    val start: Long,
    val end: Long?,
    val exactEnd: Boolean,
    val batteryStart: Int,
    val batteryEnd: Int,
    val wifi: Wifi,
    val alerted: Boolean,
) {
    /** Never negative, even if the clock was moved back meanwhile. */
    fun lengthAt(now: Long): Long = ((end ?: now) - start).coerceAtLeast(0)
}

/** The history is stored in the same CSV that can be shared, so there is only one format to trust. */
object History {
    const val HEADER = "start,end,end_exact,minutes,battery_start,battery_end,wifi,alerted"

    fun line(o: Outage, zone: ZoneId): String = listOf(
        stamp(o.start, zone),
        o.end?.let { stamp(it, zone) } ?: "",
        if (o.exactEnd) "yes" else "no",
        o.end?.let { tenths(o.lengthAt(it)) } ?: "",
        if (o.batteryStart < 0) "" else o.batteryStart.toString(),
        if (o.batteryEnd < 0) "" else o.batteryEnd.toString(),
        o.wifi.name.lowercase(),
        if (o.alerted) "yes" else "no",
    ).joinToString(",")

    fun encode(outages: List<Outage>, zone: ZoneId): String =
        (listOf(HEADER) + outages.map { line(it, zone) }).joinToString("\r\n", postfix = "\r\n")

    /** Reads what it can. A damaged line is skipped instead of losing the rest. */
    fun decode(text: String): List<Outage> = text.lineSequence()
        .map { it.trim().removePrefix("\uFEFF") }
        .filter { it.isNotEmpty() && !it.startsWith("start,") }
        .mapNotNull(::parse)
        .toList()

    private fun parse(line: String): Outage? {
        val f = line.split(",")
        if (f.size != 8) return null
        return try {
            Outage(
                start = OffsetDateTime.parse(f[0]).toInstant().toEpochMilli(),
                end = f[1].ifEmpty { null }?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() },
                exactEnd = f[2] == "yes",
                batteryStart = f[4].toIntOrNull() ?: UNKNOWN_BATTERY,
                batteryEnd = f[5].toIntOrNull() ?: UNKNOWN_BATTERY,
                wifi = Wifi.valueOf(f[6].uppercase()),
                alerted = f[7] == "yes",
            )
        } catch (_: DateTimeException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun stamp(at: Long, zone: ZoneId): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        .format(Instant.ofEpochMilli(at).truncatedTo(ChronoUnit.SECONDS).atZone(zone).toOffsetDateTime())

    /** Minutes with one decimal and a dot, whatever the phone's language. */
    private fun tenths(ms: Long): String {
        val t = (ms + 3_000) / 6_000
        return "${t / 10}.${t % 10}"
    }
}

/** "45 s", "12 min", "3 h 05 min", "2 d 4 h". */
fun formatLength(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    val min = s / 60
    val h = min / 60
    return when {
        s < 60 -> "$s s"
        min < 60 -> "$min min"
        h < 48 -> "$h h ${(min % 60).toString().padStart(2, '0')} min"
        else -> "${h / 24} d ${h % 24} h"
    }
}

/**
 * How long closed-door food stays safe, according to food safety agencies
 * (AESAN in Spain and the FDA in the US give the same figures).
 */
object Food {
    const val FRIDGE_MS = 4 * 3_600_000L
    const val HALF_FREEZER_MS = 24 * 3_600_000L
    const val FULL_FREEZER_MS = 48 * 3_600_000L
}
