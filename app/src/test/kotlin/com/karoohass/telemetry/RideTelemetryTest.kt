package com.karoohass.telemetry

import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.RideState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RideTelemetryTest {
    @Test
    fun `an idle ride reports the idle phase`() {
        assertEquals(RidePhase.IDLE, ridePhaseOf(RideState.Idle))
    }

    @Test
    fun `a recording ride reports the recording phase`() {
        assertEquals(RidePhase.RECORDING, ridePhaseOf(RideState.Recording))
    }

    @Test
    fun `a manually and an automatically paused ride both report paused`() {
        assertEquals(RidePhase.PAUSED, ridePhaseOf(RideState.Paused(auto = false)))
        assertEquals(RidePhase.PAUSED, ridePhaseOf(RideState.Paused(auto = true)))
    }

    @Test
    fun `elapsed milliseconds become whole seconds`() {
        val values = mapOf(DataType.Field.ELAPSED_TIME to 3_720_400.0)

        assertEquals(3_720L, elapsedSecondsOf(values))
    }

    @Test
    fun `a field the Karoo is not streaming stays unknown`() {
        assertNull(elapsedSecondsOf(emptyMap()))
        assertNull(elapsedSecondsOf(mapOf(DataType.Field.ELAPSED_TIME to -1.0)))
        assertNull(elapsedSecondsOf(mapOf(DataType.Field.ELAPSED_TIME to Double.POSITIVE_INFINITY)))
        assertNull(valueOf(emptyMap(), DataType.Field.SPEED))
        assertNull(valueOf(mapOf(DataType.Field.SPEED to Double.NaN), DataType.Field.SPEED))
    }

    @Test
    fun `a field is read by name, not by whichever value comes first`() {
        val values = mapOf(DataType.Field.PEDAL_POWER_BALANCE_LEFT to 47.0, DataType.Field.SPEED to 6.8)

        assertEquals(6.8, valueOf(values, DataType.Field.SPEED))
        assertNull(valueOf(values, DataType.Field.DISTANCE))
    }

    @Test
    fun `a route destination carries the distance and the estimated time`() {
        val destination =
            destinationOf(
                distanceToDestination = mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 8_400.0, DataType.Field.ON_ROUTE to 1.0),
                timeToDestination = mapOf(DataType.Field.TIME_TO_DESTINATION to 1_560.0),
            )

        assertEquals(Destination(8_400.0, 1_560L), destination)
    }

    @Test
    fun `a rider who left the route has no destination`() {
        assertNull(
            destinationOf(
                distanceToDestination = mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 8_400.0, DataType.Field.ON_ROUTE to 0.0),
                timeToDestination = mapOf(DataType.Field.TIME_TO_DESTINATION to 1_560.0),
            ),
        )
    }

    @Test
    fun `no active route means no destination`() {
        assertNull(destinationOf(emptyMap(), emptyMap()))
        assertNull(destinationOf(mapOf(DataType.Field.ON_ROUTE to 1.0), mapOf(DataType.Field.TIME_TO_DESTINATION to 1_560.0)))
    }

    @Test
    fun `a destination without an estimated time still reports the distance`() {
        val destination =
            destinationOf(
                distanceToDestination = mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 8_400.0, DataType.Field.ON_ROUTE to 1.0),
                timeToDestination = emptyMap(),
            )

        assertEquals(Destination(8_400.0, null), destination)
    }
}
