package com.karoohass.telemetry

import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.takeWhile

/**
 * Reads the ride as the Karoo reports it.
 *
 * Every field is its own stream, and the Karoo reports destination progress
 * only while a route is active. Each stream therefore starts empty, and a
 * snapshot carries only the values currently known.
 */
internal class KarooRideSource(private val karooSystem: KarooSystemService) {
    /**
     * The ride as the Karoo reports it, ending when the Karoo stops reporting the
     * ride state. Nothing honest is left to publish then, so the caller subscribes
     * again instead of carrying the last ride state forward.
     */
    fun telemetry(): Flow<RideTelemetry> =
        rideTelemetry(
            rideStates = karooSystem.rideStateEvents(),
            elapsed = karooSystem.streamValues(DataType.Type.ELAPSED_TIME),
            distance = karooSystem.streamValues(DataType.Type.DISTANCE),
            speed = karooSystem.streamValues(DataType.Type.SPEED),
            distanceToDestination = karooSystem.streamValues(DataType.Type.DISTANCE_TO_DESTINATION),
            timeToDestination = karooSystem.streamValues(DataType.Type.TIME_TO_DESTINATION),
        )
}

/**
 * Builds ride snapshots until the Karoo stops reporting the ride state.
 *
 * The ride state is reported as an absent value rather than by ending its own
 * flow: `combine` keeps a completed flow's last value and only completes once
 * every input has completed, so an ended ride-state flow would keep the last
 * ride state in every later snapshot.
 */
internal fun rideTelemetry(
    rideStates: Flow<RideState?>,
    elapsed: Flow<Map<String, Double>>,
    distance: Flow<Map<String, Double>>,
    speed: Flow<Map<String, Double>>,
    distanceToDestination: Flow<Map<String, Double>>,
    timeToDestination: Flow<Map<String, Double>>,
): Flow<RideTelemetry> {
    val progress =
        combine(rideStates, elapsed, distance, speed) { rideState, elapsedValues, distanceValues, speedValues ->
            rideState?.let { state ->
                RideTelemetry(
                    phase = ridePhaseOf(state),
                    elapsedSeconds = elapsedSecondsOf(elapsedValues),
                    distanceMeters = valueOf(distanceValues, DataType.Field.DISTANCE),
                    speedMetersPerSecond = valueOf(speedValues, DataType.Field.SPEED),
                )
            }
        }
    val destination = combine(distanceToDestination, timeToDestination, ::destinationOf)
    return combine(progress, destination) { snapshot, route -> snapshot?.copy(destination = route) }
        .takeWhile { it != null }
        .filterNotNull()
        .distinctUntilChanged()
}

/**
 * The Karoo reports the current ride state on registration, then on every change.
 *
 * A consumer the Karoo reports an error or a completion for is dropped by the Karoo
 * system, so the ride state is reported as absent rather than left at its last value.
 */
private fun KarooSystemService.rideStateEvents(): Flow<RideState?> =
    callbackFlow {
        val consumerId =
            addConsumer<RideState>(
                RideState.Params,
                onError = { message ->
                    Log.i(TELEMETRY_TAG, "the Karoo stopped reporting the ride state: $message")
                    trySend(null)
                },
                onComplete = {
                    Log.i(TELEMETRY_TAG, "the Karoo finished reporting the ride state")
                    trySend(null)
                },
            ) { state -> trySend(state) }
        awaitClose { removeConsumer(consumerId) }
    }

/**
 * A consumer the Karoo reports an error or a completion for is dropped by the Karoo
 * system, so a field reported that way reads as unknown from then on rather than
 * keeping its last value alive. Losing a field this way is logged: the consumer is
 * gone for the rest of the subscription, so it is worth seeing on a real ride.
 */
private fun KarooSystemService.streamValues(dataTypeId: String): Flow<Map<String, Double>> =
    callbackFlow {
        val consumerId =
            addConsumer<OnStreamState>(
                OnStreamState.StartStreaming(dataTypeId),
                onError = { message ->
                    Log.i(TELEMETRY_TAG, "the Karoo stopped reporting $dataTypeId: $message")
                    trySend(emptyMap())
                },
                onComplete = {
                    Log.i(TELEMETRY_TAG, "the Karoo finished reporting $dataTypeId")
                    trySend(emptyMap())
                },
            ) { event -> trySend(event.state.currentValues()) }
        awaitClose { removeConsumer(consumerId) }
    }.onStart { emit(emptyMap()) }

private fun StreamState.currentValues(): Map<String, Double> = (this as? StreamState.Streaming)?.dataPoint?.values ?: emptyMap()
