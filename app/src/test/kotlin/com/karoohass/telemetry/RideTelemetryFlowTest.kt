package com.karoohass.telemetry

import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.RideState
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RideTelemetryFlowTest {
    @Test
    fun `the ride is reported as the Karoo reports it`() =
        runBlocking {
            val snapshots =
                rideTelemetry(
                    rideStates = flowOf<RideState?>(RideState.Recording),
                    elapsed = flowOf(mapOf(DataType.Field.ELAPSED_TIME to 3_720_000.0)),
                    distance = flowOf(mapOf(DataType.Field.DISTANCE to 28_450.2)),
                    speed = flowOf(mapOf(DataType.Field.SPEED to 6.8)),
                    distanceToDestination = flowOf(emptyMap()),
                    timeToDestination = flowOf(emptyMap()),
                ).take(1).toList()

            assertEquals(
                RideTelemetry(RidePhase.RECORDING, elapsedSeconds = 3_720, distanceMeters = 28_450.2, speedMetersPerSecond = 6.8),
                snapshots.single(),
            )
        }

    @Test
    fun `an on-route rider is reported with a destination`() =
        runBlocking {
            val snapshots =
                rideTelemetry(
                    rideStates = flowOf<RideState?>(RideState.Recording),
                    elapsed = flowOf(emptyMap()),
                    distance = flowOf(emptyMap()),
                    speed = flowOf(emptyMap()),
                    distanceToDestination = flowOf(mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 8_400.0, DataType.Field.ON_ROUTE to 1.0)),
                    timeToDestination = flowOf(mapOf(DataType.Field.TIME_TO_DESTINATION to 1_560.0)),
                ).take(1).toList()

            assertEquals(Destination(8_400.0, 1_560), snapshots.single().destination)
        }

    @Test
    fun `a rider who is not on the route is reported without a destination`() =
        runBlocking {
            val snapshots =
                rideTelemetry(
                    rideStates = flowOf<RideState?>(RideState.Recording),
                    elapsed = flowOf(emptyMap()),
                    distance = flowOf(emptyMap()),
                    speed = flowOf(emptyMap()),
                    distanceToDestination = flowOf(mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 8_400.0, DataType.Field.ON_ROUTE to 0.0)),
                    timeToDestination = flowOf(mapOf(DataType.Field.TIME_TO_DESTINATION to 1_560.0)),
                ).take(1).toList()

            assertNull(snapshots.single().destination)
        }

    @Test
    fun `the snapshots end once the Karoo stops reporting the ride state`() =
        runBlocking {
            // The ride state is the only stream that ends; the others keep reporting, as they
            // do for a ride that has not stopped.
            val snapshots =
                withTimeoutOrNull(END_TIMEOUT_MILLIS) {
                    rideTelemetry(
                        rideStates = flowOf<RideState?>(RideState.Recording, null),
                        elapsed = ongoingFlow(mapOf(DataType.Field.ELAPSED_TIME to 1_000.0)),
                        distance = flowOf(emptyMap()),
                        speed = flowOf(emptyMap()),
                        distanceToDestination = flowOf(emptyMap()),
                        timeToDestination = flowOf(emptyMap()),
                    ).toList()
                }

            // Null means the snapshots never ended.
            assertEquals(listOf(RidePhase.RECORDING), snapshots?.map { it.phase })
        }

    @Test
    fun `a field the Karoo stops reporting disappears from the snapshot`() =
        runBlocking {
            val snapshots =
                rideTelemetry(
                    rideStates = flowOf<RideState?>(RideState.Recording),
                    elapsed = flowOf(mapOf(DataType.Field.ELAPSED_TIME to 1_000.0), emptyMap()),
                    distance = flowOf(emptyMap()),
                    speed = flowOf(emptyMap()),
                    distanceToDestination = flowOf(emptyMap()),
                    timeToDestination = flowOf(emptyMap()),
                ).toList()

            assertEquals(listOf(1L, null), snapshots.map { it.elapsedSeconds })
        }

    /** A stream that keeps reporting, like one belonging to a ride that has not stopped. */
    private fun ongoingFlow(values: Map<String, Double>): Flow<Map<String, Double>> =
        flow {
            emit(values)
            awaitCancellation()
        }

    private companion object {
        const val END_TIMEOUT_MILLIS = 5_000L
    }
}
