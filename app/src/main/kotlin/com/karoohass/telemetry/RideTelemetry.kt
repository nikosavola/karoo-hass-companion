package com.karoohass.telemetry

import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.RideState
import kotlin.math.roundToLong

enum class RidePhase { IDLE, RECORDING, PAUSED }

/**
 * Progress along the route the Karoo is navigating.
 *
 * Only exists while the Karoo reports the rider on route, so an absent
 * destination means "no route progress", never "zero metres to go".
 */
data class Destination(
    val distanceMeters: Double,
    val etaSeconds: Long? = null,
)

/** What the Karoo currently reports about the ride. */
data class RideTelemetry(
    val phase: RidePhase,
    val elapsedSeconds: Long? = null,
    val distanceMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
    val destination: Destination? = null,
) {
    val isActive: Boolean
        get() = phase != RidePhase.IDLE
}

internal fun ridePhaseOf(state: RideState): RidePhase =
    when (state) {
        is RideState.Idle -> RidePhase.IDLE
        is RideState.Recording -> RidePhase.RECORDING
        is RideState.Paused -> RidePhase.PAUSED
    }

/** The Karoo reports elapsed time in milliseconds. */
internal fun elapsedSecondsOf(values: Map<String, Double>): Long? =
    valueOf(values, DataType.Field.ELAPSED_TIME)
        ?.div(MILLIS_PER_SECOND)
        ?.roundToLong()

/**
 * Reads one field by the name its data type documents.
 *
 * Reading by position would take whichever value the data point listed first,
 * which is the wrong field as soon as a type carries more than one.
 */
internal fun valueOf(
    values: Map<String, Double>,
    field: String,
): Double? = values[field]?.takeIf { it.isFinite() && it >= 0 }

internal fun destinationOf(
    distanceToDestination: Map<String, Double>,
    timeToDestination: Map<String, Double>,
): Destination? {
    val distance = distanceToDestination[DataType.Field.DISTANCE_TO_DESTINATION]?.takeIf { it.isFinite() && it >= 0 } ?: return null
    if (distanceToDestination[DataType.Field.ON_ROUTE] == OFF_ROUTE) return null
    val eta = timeToDestination[DataType.Field.TIME_TO_DESTINATION]?.takeIf { it.isFinite() && it >= 0 }?.roundToLong()
    return Destination(distance, eta)
}

private const val MILLIS_PER_SECOND = 1_000.0
private const val OFF_ROUTE = 0.0
