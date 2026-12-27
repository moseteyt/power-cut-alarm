package io.github.moseteyt.powercutalarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val MIN = 60_000L
private const val T0 = 1_798_350_000_000L

class RulesTest {
    private val rules = Rules(delayMs = MIN, requireWifiLoss = false)
    private val strict = rules.copy(requireWifiLoss = true)
    private val mains = State(phase = Phase.MAINS)

    /** Plays events in order and collects everything that had to be done. */
    private fun play(from: State, rules: Rules, vararg events: Event): Pair<State, List<Effect>> {
        var s = from
        val done = mutableListOf<Effect>()
        for (e in events) step(s, e, rules).let { s = it.state; done += it.effects }
        return s to done
    }

    private fun List<Effect>.told() = filterIsInstance<Effect.Tell>().map { it.message }
    private fun List<Effect>.records() = filterIsInstance<Effect.Record>().map { it.outage }

    @Test
    fun `alerts once the delay is over, not before`() {
        val (pending, first) = play(mains, rules, Event.PowerLost(T0, 80, wifi = true))
        assertEquals(Phase.PENDING, pending.phase)
        assertEquals(listOf(Effect.CheckAt(T0 + MIN)), first)

        val (still, early) = play(pending, rules, Event.Check(T0 + MIN - 1, 80))
        assertEquals(Phase.PENDING, still.phase)
        assertEquals(listOf(Effect.CheckAt(T0 + MIN)), early)

        val (out, due) = play(pending, rules, Event.Check(T0 + MIN, 79))
        assertEquals(Phase.OUTAGE, out.phase)
        assertEquals(Effect.StartSound, due.first())
        assertEquals(listOf(Message.CUT), due.told())
        assertEquals(T0, (due[1] as Effect.Tell).outage.start)
    }

    @Test
    fun `with no delay it alerts at once`() {
        val (s, done) = play(mains, rules.copy(delayMs = 0), Event.PowerLost(T0, 80, wifi = false))
        assertEquals(Phase.OUTAGE, s.phase)
        assertEquals(listOf(Message.CUT), done.told())
    }

    @Test
    fun `a flicker is written down but bothers nobody`() {
        val (s, done) = play(mains, rules, Event.PowerLost(T0, 80, true), Event.PowerBack(T0 + 5_000, 80))
        assertEquals(Phase.MAINS, s.phase)
        assertTrue(done.told().isEmpty())
        assertFalse(done.contains(Effect.StartSound))
        val o = done.records().single()
        assertEquals(5_000L, o.lengthAt(0))
        assertFalse(o.alerted)
        assertEquals(Wifi.STAYED, o.wifi)
    }

    @Test
    fun `power has to stay back before it is announced`() {
        val (s, done) = play(
            mains, rules,
            Event.PowerLost(T0, 80, true),
            Event.Check(T0 + MIN, 80),
            Event.PowerBack(T0 + 10 * MIN, 70),
        )
        assertEquals(Phase.RETURNING, s.phase)
        assertEquals(listOf(Message.CUT), done.told())
        assertTrue(done.contains(Effect.StopSound))

        val (after, late) = play(s, rules, Event.Check(T0 + 10 * MIN + 30_000, 71))
        assertEquals(State(phase = Phase.MAINS), after)
        assertEquals(listOf(Message.BACK), late.told())
        val o = late.records().single()
        // The outage ended when the power came back, not when we became sure of it.
        assertEquals(10 * MIN, o.lengthAt(0))
        assertEquals(80, o.batteryStart)
        assertEquals(70, o.batteryEnd)
        assertTrue(o.alerted && o.exactEnd)
    }

    @Test
    fun `a supply that comes and goes is one outage with one alert`() {
        val events = mutableListOf<Event>(Event.PowerLost(T0, 90, true), Event.Check(T0 + MIN, 90))
        for (i in 1..20) {
            events += Event.PowerBack(T0 + MIN + i * 20_000, 90)
            events += Event.PowerLost(T0 + MIN + i * 20_000 + 10_000, 90, false)
        }
        events += Event.PowerBack(T0 + 60 * MIN, 60)
        events += Event.Check(T0 + 61 * MIN, 60)
        val (s, done) = play(mains, rules, *events.toTypedArray())
        assertEquals(Phase.MAINS, s.phase)
        assertEquals(listOf(Message.CUT, Message.BACK), done.told())
        assertEquals(60 * MIN, done.records().single().lengthAt(0))
    }

    @Test
    fun `when Wi-Fi stays on it waits, and alerts as soon as Wi-Fi drops`() {
        val (waiting, done) = play(mains, strict, Event.PowerLost(T0, 80, wifi = true), Event.Check(T0 + MIN, 80))
        assertEquals(Phase.PENDING, waiting.phase)
        assertTrue(waiting.looksUnplugged(strict))
        assertTrue(done.told().isEmpty())

        val (out, late) = play(waiting, strict, Event.WifiLost(T0 + 90 * MIN))
        assertEquals(Phase.OUTAGE, out.phase)
        assertEquals(Wifi.LOST, (late[1] as Effect.Tell).outage.wifi)
        assertEquals("the outage began with the charger", T0, out.lostAt)
    }

    @Test
    fun `losing Wi-Fi early does not skip the delay`() {
        val (s, done) = play(mains, strict, Event.PowerLost(T0, 80, true), Event.WifiLost(T0 + 5_000))
        assertEquals(Phase.PENDING, s.phase)
        assertTrue(done.told().isEmpty())
        assertEquals(listOf(Message.CUT), play(s, strict, Event.Check(T0 + MIN, 80)).second.told())
    }

    @Test
    fun `without Wi-Fi to compare with, it alerts anyway`() {
        val (s, _) = play(mains, strict, Event.PowerLost(T0, 80, wifi = false), Event.Check(T0 + MIN, 80))
        assertEquals("better a false alarm than a silent one", Phase.OUTAGE, s.phase)
        assertEquals(Wifi.UNKNOWN, s.outage(true).wifi)
    }

    @Test
    fun `low battery is told once`() {
        val out = play(mains, rules, Event.PowerLost(T0, 40, false), Event.Check(T0 + MIN, 40)).first
        val (s, done) = play(
            out, rules,
            Event.Check(T0 + 40 * MIN, 16), Event.Check(T0 + 70 * MIN, 15), Event.Check(T0 + 100 * MIN, 9),
        )
        assertEquals(listOf(Message.LOW_BATTERY), done.told())
        assertTrue(s.lowBatteryTold)
        assertEquals("an unknown level is not a low one", emptyList<Message>(), play(out, rules, Event.Check(T0 + 90 * MIN, UNKNOWN_BATTERY)).second.told())
    }

    @Test
    fun `starting unplugged does not cry wolf`() {
        val (s, done) = play(State(), rules, Event.PowerLost(T0, 50, true), Event.Check(T0 + 60 * MIN, 50), Event.WifiLost(T0))
        assertEquals(State(), s)
        assertTrue(done.isEmpty())
        assertEquals(Phase.MAINS, play(s, rules, Event.PowerBack(T0, 50)).first.phase)
    }

    @Test
    fun `after a restart it carries on with the outage`() {
        val out = play(mains, rules, Event.PowerLost(T0, 40, true), Event.Check(T0 + MIN, 40)).first
        val same = resume(out, powered = false, battery = 30, wifi = false, now = T0 + 50 * MIN, rules = rules)
        assertEquals(Phase.OUTAGE, same.state.phase)
        assertTrue("no second alert", same.effects.told().isEmpty())

        val back = resume(out, powered = true, battery = 5, wifi = true, now = T0 + 300 * MIN, rules = rules)
        assertEquals(Phase.RETURNING, back.state.phase)
        val end = step(back.state, Event.Check(T0 + 301 * MIN, 6), rules).effects
        assertFalse("nobody saw when it came back", end.records().single().exactEnd)
        assertEquals(listOf(Message.BACK), end.told())
    }

    @Test
    fun `a cut that happens while the phone restarts is noticed`() {
        val s = resume(mains, powered = false, battery = 80, wifi = false, now = T0, rules = rules).state
        assertEquals(Phase.PENDING, s.phase)
        assertEquals(State(), resume(State(), powered = false, battery = 80, wifi = false, now = T0, rules = rules).state)
        assertEquals(Phase.MAINS, resume(State(), powered = true, battery = 80, wifi = false, now = T0, rules = rules).state.phase)
        assertEquals(mains, resume(mains, powered = true, battery = 80, wifi = false, now = T0, rules = rules).state)
    }

    @Test
    fun `stopping closes the open outage without inventing its end`() {
        assertEquals(Step(State()), stop(mains, T0, 80))
        val out = play(mains, rules, Event.PowerLost(T0, 40, true), Event.Check(T0 + MIN, 40)).first
        val o = stop(out, T0 + 5 * MIN, 38).effects.records().single()
        assertFalse(o.exactEnd)
        assertTrue(o.alerted)
        assertEquals(5 * MIN, o.lengthAt(0))
    }

    @Test
    fun `an open outage has no end`() {
        val out = play(mains, rules, Event.PowerLost(T0, 40, true), Event.Check(T0 + MIN, 40)).first
        assertNull(out.outage(true).end)
        assertEquals(3 * MIN, out.outage(true).lengthAt(T0 + 3 * MIN))
        assertEquals("clock moved back", 0L, out.outage(true).lengthAt(T0 - MIN))
    }

    /** Whatever happens in whatever order, people get one alert and one all-clear per outage. */
    @Test
    fun `random supplies never break the promises`() {
        val random = Random(20261227)
        repeat(4_000) {
            val r = Rules(listOf(0L, 30_000L, MIN, 10 * MIN).random(random), random.nextBoolean())
            var s = mains
            var now = T0
            var alerts = 0
            var clears = 0
            var recorded = 0
            var ringing = false
            repeat(60) {
                now += random.nextLong(1, 15 * MIN)
                val battery = random.nextInt(-1, 101)
                val before = s
                val event = when (random.nextInt(5)) {
                    0, 1 -> Event.PowerLost(now, battery, random.nextBoolean())
                    2 -> Event.PowerBack(now, battery, random.nextBoolean())
                    3 -> Event.WifiLost(now)
                    else -> Event.Check(now, battery)
                }
                val done = step(s, event, r)
                s = done.state
                for (e in done.effects) when (e) {
                    is Effect.StartSound -> { assertFalse(ringing); ringing = true }
                    is Effect.StopSound -> { assertTrue(ringing); ringing = false }
                    is Effect.Record -> {
                        recorded++
                        assertTrue(e.outage.end!! >= e.outage.start)
                    }
                    is Effect.Tell -> when (e.message) {
                        Message.CUT -> { alerts++; assertEquals(alerts, clears + 1) }
                        Message.BACK -> { clears++; assertEquals(alerts, clears) }
                        Message.LOW_BATTERY -> assertEquals(Phase.OUTAGE, s.phase)
                    }
                    is Effect.CheckAt -> assertTrue("a check in the past would spin", e.at >= now)
                }
                assertEquals("sound only during an outage", s.phase == Phase.OUTAGE, ringing)
                if (before.phase == Phase.PENDING && s.phase == Phase.MAINS) assertEquals(1, done.effects.size)
            }
            assertTrue(recorded >= clears)
        }
    }
}
