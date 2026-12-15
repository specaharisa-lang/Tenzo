package com.tenzo.notch

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Clamped damped-spring solver so animations feel elastic without exploding
 * after frame drops or background pauses.
 */
class DampedSpring(
    initialValue: Float = 0f,
    var stiffness: Float = 260f,
    var dampingRatio: Float = 0.72f,
    private val epsilon: Float = 0.002f
) {
    var current: Float = initialValue
        private set
    var target: Float = initialValue
        private set
    var velocity: Float = 0f
        private set

    fun snapTo(value: Float) {
        current = value
        target = value
        velocity = 0f
    }

    fun animateTo(newTarget: Float) {
        target = newTarget
    }

    fun isSettled(): Boolean {
        return abs(target - current) <= epsilon && abs(velocity) <= epsilon
    }

    /**
     * Advances the spring by [dtSeconds] (clamped to 0.05s for stability).
     * Returns true while still moving.
     */
    fun step(dtSeconds: Float): Boolean {
        val dt = dtSeconds.coerceIn(0.001f, 0.05f)
        val omega = sqrt(max(1f, stiffness))
        val damping = 2f * dampingRatio * omega

        val displacement = current - target
        val accel = (-stiffness * displacement) - (damping * velocity)

        velocity += accel * dt
        current += velocity * dt

        if (isSettled()) {
            current = target
            velocity = 0f
            return false
        }
        return true
    }
}
