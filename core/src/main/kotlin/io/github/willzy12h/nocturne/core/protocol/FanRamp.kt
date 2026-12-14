package io.github.willzy12h.nocturne.core.protocol

import kotlin.math.abs

/** Manual fan targets, in the unit's 0..19 scale. Off is a separate command. Every intermediate
 * target uses the same validation and acknowledgement as a normal adjustment. */
object FanRamp {
    data class Point(val fanStep: Int, val atMillis: Long)

    fun between(from: Int, to: Int): List<Point> {
        require(from in 0..19 && to in 0..19)
        // Preserve a deliberate one-step press, even at the same target.
        if (abs(to - from) <= 1) return listOf(Point(to, 0))
        val rising = to > from
        var current = from
        var elapsed = 0L
        return buildList {
            while (current != to) {
                val left = abs(to - current)
                val stride = if (rising && current >= 13) 2 else 3
                val count = if (left == stride + 1) 2 else minOf(left, stride)
                repeat(count) {
                    // Quicker below 40%, gentler at high airflow. 40→100 takes 7s, 100→40 takes 3s.
                    elapsed += when {
                        !rising -> 250L
                        current < 7 -> 125L
                        current < 10 -> if (current == 9) 334L else 333L
                        current < 13 -> 500L
                        else -> 750L
                    }
                    current += if (rising) 1 else -1
                }
                add(Point(current, elapsed))
            }
        }
    }
}
