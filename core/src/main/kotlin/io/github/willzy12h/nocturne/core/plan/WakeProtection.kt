package io.github.willzy12h.nocturne.core.plan

import java.time.DayOfWeek

import kotlinx.serialization.Serializable

@Serializable
data class WakingDayRule(val usualMinute: Int, val firstMinute: Int, val lastMinute: Int) {
    fun valid(): Boolean = firstMinute in 0..1439 && lastMinute in 0..1439 &&
        firstMinute < lastMinute && usualMinute in firstMinute..lastMinute
}

@Serializable
data class WakeProtection(val default: WakingDayRule, val days: Map<DayOfWeek, WakingDayRule> = emptyMap()) {
    fun rule(day: DayOfWeek): WakingDayRule = days[day]?.takeIf { it.valid() } ?: default

    companion object {
        fun fromUsualWake(minute: Int): WakeProtection =
            WakeProtection(WakingDayRule(minute, (minute - 120).coerceAtLeast(0), (minute + 120).coerceAtMost(1439)))
    }
}

@Serializable
data class TonightWakeWindow(val wakingDate: String, val firstMinute: Int, val lastMinute: Int) {
    fun valid(): Boolean = firstMinute in 0..1439 && lastMinute in 0..1439 && firstMinute < lastMinute
}
