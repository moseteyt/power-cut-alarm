package io.github.moseteyt.powercutalarm

/*
 * The decisions, kept free of Android so they can be tested exhaustively.
 *
 * step(state, event) returns the new state and what has to be done about it. Times are
 * milliseconds since 1970 and are always passed in; nothing here reads a clock.
 */

const val UNKNOWN_BATTERY = -1

/** What the phone believes about the mains supply. */
enum class Phase {
    /** Watching began with the charger already disconnected: there is nothing to lose yet. */
    WAITING,
    MAINS,

    /** The charger went dead, but for less than the chosen delay, or Wi-Fi hints it was only unplugged. */
    PENDING,
    OUTAGE,

    /** Power is back; wait a moment to see whether it stays before saying so. */
    RETURNING,
}

data class State(
    val phase: Phase = Phase.WAITING,
    val lostAt: Long = 0,
    val returnedAt: Long = 0,
    val returnedExactly: Boolean = true,
    val batteryAtStart: Int = UNKNOWN_BATTERY,
    val batteryAtReturn: Int = UNKNOWN_BATTERY,
    /** Wi-Fi was connected when the power went, so its loss means something. */
    val hadWifi: Boolean = false,
    val wifiLost: Boolean = false,
    val lowBatteryTold: Boolean = false,
)

data class Rules(
    val delayMs: Long,
    /** Only alert if Wi-Fi also drops (when it was connected). */
    val requireWifiLoss: Boolean,
    val settleMs: Long = 30_000,
    val recheckMs: Long = 30 * 60_000,
    val lowBattery: Int = 15,
)

sealed interface Event {
    val at: Long

    /** [wifi]: connected right now, or it dropped within the last minute. */
    data class PowerLost(override val at: Long, val battery: Int, val wifi: Boolean) : Event

    /** [exact] is false when the phone was off meanwhile and only knows that power is back now. */
    data class PowerBack(override val at: Long, val battery: Int, val exact: Boolean = true) : Event

    data class WifiLost(override val at: Long) : Event

    data class Check(override val at: Long, val battery: Int) : Event
}

enum class Message { CUT, BACK, LOW_BATTERY }

sealed interface Effect {
    data class CheckAt(val at: Long) : Effect
    data object StartSound : Effect
    data object StopSound : Effect
    data class Tell(val message: Message, val outage: Outage) : Effect
    data class Record(val outage: Outage) : Effect
}

data class Step(val state: State, val effects: List<Effect> = emptyList())

fun step(state: State, event: Event, rules: Rules): Step = when (event) {
    is Event.PowerLost -> onPowerLost(state, event, rules)
    is Event.PowerBack -> onPowerBack(state, event, rules)
    is Event.WifiLost -> onWifiLost(state, event, rules)
    is Event.Check -> onCheck(state, event, rules)
}

private fun onPowerLost(state: State, event: Event.PowerLost, rules: Rules): Step = when (state.phase) {
    Phase.MAINS -> considerAlert(
        State(
            phase = Phase.PENDING,
            lostAt = event.at,
            batteryAtStart = event.battery,
            hadWifi = event.wifi,
        ),
        event.at,
        rules,
    )
    // It came back for a few seconds only: the same outage goes on, and nobody was told otherwise.
    Phase.RETURNING -> Step(
        state.copy(phase = Phase.OUTAGE, returnedAt = 0, returnedExactly = true),
        listOf(Effect.StartSound, Effect.CheckAt(event.at + rules.recheckMs)),
    )
    Phase.WAITING, Phase.PENDING, Phase.OUTAGE -> Step(state)
}

private fun onPowerBack(state: State, event: Event.PowerBack, rules: Rules): Step = when (state.phase) {
    Phase.WAITING -> Step(State(phase = Phase.MAINS))
    Phase.PENDING -> {
        val ended = state.returned(event)
        Step(State(phase = Phase.MAINS), listOf(Effect.Record(ended.outage(alerted = false))))
    }
    Phase.OUTAGE -> Step(
        state.returned(event).copy(phase = Phase.RETURNING),
        listOf(Effect.StopSound, Effect.CheckAt(event.at + rules.settleMs)),
    )
    Phase.MAINS, Phase.RETURNING -> Step(state)
}

private fun onWifiLost(state: State, event: Event.WifiLost, rules: Rules): Step = when (state.phase) {
    Phase.PENDING -> considerAlert(state.copy(wifiLost = true), event.at, rules)
    Phase.OUTAGE -> Step(state.copy(wifiLost = true))
    else -> Step(state)
}

private fun onCheck(state: State, event: Event.Check, rules: Rules): Step = when (state.phase) {
    Phase.PENDING -> considerAlert(state, event.at, rules)
    Phase.OUTAGE -> {
        val next = Effect.CheckAt(event.at + rules.recheckMs)
        if (!state.lowBatteryTold && event.battery in 0..rules.lowBattery) {
            Step(
                state.copy(lowBatteryTold = true),
                listOf(Effect.Tell(Message.LOW_BATTERY, state.outage(alerted = true)), next),
            )
        } else {
            Step(state, listOf(next))
        }
    }
    Phase.RETURNING -> if (event.at >= state.returnedAt + rules.settleMs) {
        val outage = state.outage(alerted = true)
        Step(State(phase = Phase.MAINS), listOf(Effect.Record(outage), Effect.Tell(Message.BACK, outage)))
    } else {
        Step(state, listOf(Effect.CheckAt(state.returnedAt + rules.settleMs)))
    }
    Phase.WAITING, Phase.MAINS -> Step(state)
}

/** Alert if the delay is over, unless Wi-Fi is still there and the user wants both signs. */
private fun considerAlert(state: State, now: Long, rules: Rules): Step {
    val due = state.lostAt + rules.delayMs
    if (now < due) return Step(state, listOf(Effect.CheckAt(due)))
    if (state.looksUnplugged(rules)) return Step(state)
    val out = state.copy(phase = Phase.OUTAGE)
    return Step(
        out,
        listOf(
            Effect.StartSound,
            Effect.Tell(Message.CUT, out.outage(alerted = true)),
            Effect.CheckAt(now + rules.recheckMs),
        ),
    )
}

/** Wi-Fi was there and still is: somebody may simply have pulled the plug. */
fun State.looksUnplugged(rules: Rules): Boolean = rules.requireWifiLoss && hadWifi && !wifiLost

/**
 * Puts a saved state in line with reality after the phone or the app was restarted.
 * What happened in between is unknown, so an outage that ended meanwhile is marked inexact.
 */
fun resume(state: State, powered: Boolean, battery: Int, wifi: Boolean, now: Long, rules: Rules): Step = when {
    powered && (state.phase == Phase.PENDING || state.phase == Phase.OUTAGE) ->
        step(state, Event.PowerBack(now, battery, exact = false), rules)
    powered && state.phase == Phase.WAITING -> step(state, Event.PowerBack(now, battery), rules)
    !powered && (state.phase == Phase.MAINS || state.phase == Phase.RETURNING) ->
        step(state, Event.PowerLost(now, battery, wifi), rules)
    else -> step(state, Event.Check(now, battery), rules)
}

/** The user stops watching: close whatever was open, without claiming to know how it ended. */
fun stop(state: State, now: Long, battery: Int): Step {
    val open = state.phase == Phase.PENDING || state.phase == Phase.OUTAGE || state.phase == Phase.RETURNING
    if (!open) return Step(State())
    val ended = if (state.phase == Phase.RETURNING) state else state.returned(Event.PowerBack(now, battery, exact = false))
    return Step(State(), listOf(Effect.StopSound, Effect.Record(ended.outage(alerted = state.phase != Phase.PENDING))))
}

private fun State.returned(event: Event.PowerBack) =
    copy(returnedAt = event.at, returnedExactly = event.exact, batteryAtReturn = event.battery)

fun State.outage(alerted: Boolean) = Outage(
    start = lostAt,
    end = returnedAt.takeIf { it > 0 },
    exactEnd = returnedExactly,
    batteryStart = batteryAtStart,
    batteryEnd = batteryAtReturn,
    wifi = if (!hadWifi) Wifi.UNKNOWN else if (wifiLost) Wifi.LOST else Wifi.STAYED,
    alerted = alerted,
)
