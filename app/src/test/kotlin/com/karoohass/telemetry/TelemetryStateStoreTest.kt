package com.karoohass.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TelemetryStateStoreTest {
    @Test
    fun `a stored ride is a ride Home Assistant has not been told has ended`() {
        assertEquals(RidePhase.RECORDING, unfinishedRide(RidePhase.RECORDING.name))
        assertEquals(RidePhase.PAUSED, unfinishedRide(RidePhase.PAUSED.name))
    }

    @Test
    fun `a stored idle ride is not a ride in progress`() {
        assertNull(unfinishedRide(RidePhase.IDLE.name))
    }

    @Test
    fun `nothing stored is no ride`() {
        assertNull(unfinishedRide(null))
        assertNull(unfinishedRide(""))
    }

    @Test
    fun `a stored ride this build does not recognise is no ride`() {
        assertNull(unfinishedRide("SOMETHING_ELSE"))
    }
}
