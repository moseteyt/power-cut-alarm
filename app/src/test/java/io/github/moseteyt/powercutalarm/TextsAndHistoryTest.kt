package io.github.moseteyt.powercutalarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

class TextsAndHistoryTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private fun ms(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    @Test
    fun `phone numbers are cleaned`() {
        val p = PhoneNumbers.parse("+44 7700 900 123, (555) 010-0199; 0044.7700.900.124\n+447700900123\n\n")
        assertEquals(listOf("+447700900123", "5550100199", "00447700900124"), p.valid)
        assertTrue(p.rejected.isEmpty())
    }

    @Test
    fun `emergency and short numbers are never accepted`() {
        val p = PhoneNumbers.parse("112, 911; 061\n25568\nmum\n+44 77OO 900 123\n12345678901234567")
        assertTrue(p.valid.isEmpty())
        assertEquals(listOf("112", "911", "061", "25568", "mum", "+44 77OO 900 123", "12345678901234567"), p.rejected)
    }

    @Test
    fun `Arabic digits work and the list has a limit`() {
        assertEquals(listOf("+447700900123"), PhoneNumbers.parse("+٤٤ ٧٧٠٠ ٩٠٠ ١٢٣").valid)
        val many = (0..7).joinToString("\n") { "555010010$it" }
        assertEquals(5, PhoneNumbers.parse(many).valid.size)
        assertEquals(3, PhoneNumbers.parse(many).rejected.size)
    }

    @Test
    fun `texts have a daily cap`() {
        val now = 1_798_350_000_000L
        val hour = 3_600_000L
        val ten = (1..10).map { now - it * hour }
        assertFalse(SmsBudget.allows(ten, now))
        assertTrue("older ones no longer count", SmsBudget.allows(ten, now + 15 * hour))
        assertTrue(SmsBudget.allows(emptyList(), now))
        assertTrue("a clock that was years ahead does not block it", SmsBudget.allows(List(10) { now + 400 * 24 * hour }, now))
    }

    @Test
    fun `accents are dropped only when that is enough for a cheap text`() {
        assertEquals("Corte de luz en Almeria desde las 14:03. Bateria: 82 %.", Gsm.simplify("Corte de luz en Almería desde las 14:03. Batería: 82\u00A0%."))
        assertEquals("ñ and é are in the alphabet", "Peña del Águila é".replace("Á", "A"), Gsm.simplify("Peña del Águila é"))
        val arabic = "انقطع التيار في المنزل"
        assertEquals(arabic, Gsm.simplify(arabic))
        val mixed = "Batería en المنزل"
        assertEquals("all or nothing", mixed, Gsm.simplify(mixed))
        assertTrue(Gsm.fits("Price: 5€ [ok]"))
    }

    @Test
    fun `history survives a round trip across a clock change`() {
        // Spain goes from UTC+1 to UTC+2 during this outage: 2 h 10 min of real time.
        val o = Outage(ms("2027-03-28T01:30:00+01:00"), ms("2027-03-28T04:40:00+02:00"), true, 90, 71, Wifi.LOST, true)
        val csv = History.encode(listOf(o), madrid)
        assertEquals(
            "start,end,end_exact,minutes,battery_start,battery_end,wifi,alerted\r\n" +
                "2027-03-28T01:30:00+01:00,2027-03-28T04:40:00+02:00,yes,130.0,90,71,lost,yes\r\n",
            csv,
        )
        assertEquals(listOf(o), History.decode(csv))
    }

    @Test
    fun `unknown values stay unknown`() {
        val o = Outage(ms("2026-12-27T14:03:05+01:00"), null, false, UNKNOWN_BATTERY, UNKNOWN_BATTERY, Wifi.UNKNOWN, false)
        val csv = History.encode(listOf(o), madrid)
        assertTrue(csv.contains("2026-12-27T14:03:05+01:00,,no,,,,unknown,no"))
        assertEquals(listOf(o), History.decode(csv))
    }

    @Test
    fun `one damaged line does not lose the rest`() {
        val good = "2026-12-27T14:03:05+01:00,2026-12-27T14:13:05+01:00,yes,10.0,80,78,stayed,yes"
        val text = "\uFEFF${History.HEADER}\n$good\nrubbish\n2026-99-99T00:00:00Z,,no,,,,lost,no\n${good.replace("stayed", "maybe")}\n${good.dropLast(20)}\n$good"
        assertEquals(2, History.decode(text).size)
        assertTrue(History.decode("").isEmpty())
    }

    @Test
    fun `lengths read naturally`() {
        val min = 60_000L
        val h = 60 * min
        assertEquals("0 s", formatLength(-5))
        assertEquals("59 s", formatLength(59_999))
        assertEquals("1 min", formatLength(min))
        assertEquals("59 min", formatLength(h - 1))
        assertEquals("3 h 05 min", formatLength(3 * h + 5 * min))
        assertEquals("47 h 59 min", formatLength(48 * h - 1))
        assertEquals("2 d 4 h", formatLength(52 * h + 59 * min))
    }
}
