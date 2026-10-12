package com.karoohass.telemetry

import android.content.Context

/**
 * Remembers the ride Home Assistant was last told is running.
 *
 * The publish schedule lives in memory, and so does the service process around
 * it. Without this, a process killed between the last ride update and the end
 * of the ride would leave Home Assistant believing the ride is still running,
 * because the restarted schedule has no idea it ever told Home Assistant
 * anything.
 */
internal class TelemetryStateStore(context: Context) {
    private val prefs = context.getSharedPreferences("ride_telemetry_state", Context.MODE_PRIVATE)

    /** The ride Home Assistant has been told about and has not been told has ended. */
    fun loadUnfinishedRide(): RidePhase? = unfinishedRide(prefs.getString(RIDE_KEY, null))

    fun saveUnfinishedRide(phase: RidePhase) = prefs.edit().putString(RIDE_KEY, phase.name).apply()

    fun clearUnfinishedRide() = prefs.edit().remove(RIDE_KEY).apply()

    private companion object {
        const val RIDE_KEY = "unfinishedRide"
    }
}

/**
 * The stored ride, or null when Home Assistant has been told the ride is over.
 *
 * A stored idle phase is not a ride in progress, whatever wrote it, and a stored
 * value this build does not recognise is no ride at all.
 */
internal fun unfinishedRide(stored: String?): RidePhase? =
    stored
        ?.let { name -> RidePhase.entries.firstOrNull { it.name == name } }
        ?.takeIf { it != RidePhase.IDLE }
