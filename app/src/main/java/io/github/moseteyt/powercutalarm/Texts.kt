package io.github.moseteyt.powercutalarm

import java.text.Normalizer

object PhoneNumbers {
    const val MAX = 5

    data class Parsed(val valid: List<String>, val rejected: List<String>)

    /**
     * One number per line, or separated by commas or semicolons. Spaces, dots, dashes and brackets
     * are ignored. Anything under 7 digits is refused so that an emergency or premium short number
     * (112, 911, 5555…) can never be texted automatically.
     */
    fun parse(text: String): Parsed {
        val valid = LinkedHashSet<String>()
        val rejected = mutableListOf<String>()
        for (piece in text.split('\n', '\r', ',', ';')) {
            val shown = piece.trim()
            if (shown.isEmpty()) continue
            val n = shown.filterNot { it.isWhitespace() || it in "-.()/\u00A0\u202A\u202C\u200E" }
                .map { c -> if (c.isDigit()) '0' + c.digitToInt() else c }
                .joinToString("")
            val ok = Regex("""\+?[0-9]{7,15}""").matches(n) && valid.size < MAX
            if (ok) valid += n else rejected += shown
        }
        return Parsed(valid.toList(), rejected)
    }
}

/** A supply that comes and goes must not run up a bill: there is a daily cap on automatic texts. */
object SmsBudget {
    const val PER_DAY = 10
    private const val DAY_MS = 24 * 3_600_000L

    /** Batches sent in the last 24 hours. A clock set back does not lock the cap for ever. */
    fun recent(sent: List<Long>, now: Long): List<Long> = sent.filter { it in (now - DAY_MS + 1)..(now + DAY_MS) }

    fun allows(sent: List<Long>, now: Long): Boolean = recent(sent, now).size < PER_DAY
}

/**
 * A single character outside the GSM alphabet (á, í, ó, ú…) cuts a text message from 160 to 70
 * characters, and operators charge for each part. If dropping accents is enough to fit the
 * alphabet, do it; if not (Arabic, Cyrillic…), leave the text exactly as it was.
 */
object Gsm {
    private const val BASIC =
        "@£\$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?" +
            "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"
    private const val EXTENDED = "^{}\\[~]|€"
    private val ALPHABET = (BASIC + EXTENDED).toSet()

    fun fits(text: String): Boolean = text.all { it in ALPHABET }

    fun simplify(text: String): String {
        val plain = buildString {
            for (c in Normalizer.normalize(text, Normalizer.Form.NFC)) {
                when {
                    c in ALPHABET -> append(c)
                    c == '\u00A0' || c == '\u202F' -> append(' ')
                    c == '’' || c == '‘' -> append('\'')
                    c == '“' || c == '”' || c == '«' || c == '»' -> append('"')
                    c == '–' || c == '—' -> append('-')
                    c == '…' -> append("...")
                    else -> append(Normalizer.normalize(c.toString(), Normalizer.Form.NFD).filter { it.code !in 0x300..0x36F })
                }
            }
        }
        return if (fits(plain)) plain else text
    }
}
