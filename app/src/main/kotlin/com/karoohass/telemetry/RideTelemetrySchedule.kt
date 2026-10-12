package com.karoohass.telemetry

/**
 * Decides which ride updates are worth publishing.
 *
 * The Karoo reports elapsed time and distance every second; a rider's Home
 * Assistant only needs a steady cadence, plus the moments a ride starts,
 * pauses, resumes and ends.
 *
 * [initialPhase] is the ride Home Assistant was last told is running and has not
 * been told has ended, so a service restart can still end it.
 */
internal class RideTelemetrySchedule(
    private val publishIntervalMillis: Long = PUBLISH_INTERVAL_MILLIS,
    initialPhase: RidePhase? = null,
) {
    private var publishedPhase: RidePhase? = initialPhase
    private var publishedAtMillis: Long? = null

    /**
     * The snapshot to publish now, or null when this update adds nothing new.
     *
     * [nowMillis] is a monotonic reading, so a wall-clock correction cannot disturb
     * the interval. [rideEndingStillNeeded] asks for a ride ending Home Assistant has
     * not taken to be offered again, which the caller stops asking for eventually.
     */
    fun documentFor(
        telemetry: RideTelemetry,
        nowMillis: Long,
        rideEndingStillNeeded: Boolean = false,
    ): RideTelemetry? {
        val intervalElapsed = publishedAtMillis?.let { nowMillis - it >= publishIntervalMillis } ?: true
        if (!telemetry.isActive) {
            // One last document tells the rider's automations the ride is over. Later idle
            // updates say nothing new, unless Home Assistant never took that document and the
            // caller still wants it offered. Even then it goes out at the interval and no
            // faster: a ride left switched on produces idle updates indefinitely, and a
            // retry for each of them would hammer a battery-powered device for hours.
            val rideJustEnded = publishedPhase != null && publishedPhase != RidePhase.IDLE
            if (!rideJustEnded && !(rideEndingStillNeeded && intervalElapsed)) return null
            publishedPhase = RidePhase.IDLE
            publishedAtMillis = nowMillis
            return telemetry
        }
        val phaseChanged = publishedPhase != telemetry.phase
        if (!phaseChanged && !intervalElapsed) return null
        publishedPhase = telemetry.phase
        publishedAtMillis = nowMillis
        return telemetry
    }

    /** Forget the cadence, so the next active update goes out immediately. */
    fun reset() {
        publishedPhase = null
        publishedAtMillis = null
    }
}

internal const val PUBLISH_INTERVAL_MILLIS = 30_000L
