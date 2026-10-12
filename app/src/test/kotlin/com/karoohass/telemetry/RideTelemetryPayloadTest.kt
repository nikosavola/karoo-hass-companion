package com.karoohass.telemetry

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RideTelemetryPayloadTest {
    @Test
    fun `a recording ride reports every field the Karoo is streaming`() {
        val payload =
            payloadOf(
                RideTelemetry(
                    phase = RidePhase.RECORDING,
                    elapsedSeconds = 3_720,
                    distanceMeters = 28_450.2,
                    speedMetersPerSecond = 6.8,
                    destination = Destination(8_400.0, 1_560),
                ),
            )

        assertEquals("recording", payload.getString("ride_state"))
        assertEquals(3_720L, payload.getLong("elapsed_seconds"))
        assertEquals(28_450.2, payload.getDouble("distance_m"), 0.001)
        assertEquals(6.8, payload.getDouble("speed_mps"), 0.001)
        assertEquals(8_400.0, payload.getDouble("distance_to_destination_m"), 0.001)
        assertEquals(1_560L, payload.getLong("eta_seconds"))
        assertEquals("2023-11-14T22:13:20Z", payload.getString("sent_at"))
    }

    @Test
    fun `a paused ride is reported in the rider's terms`() {
        assertEquals("paused", payloadOf(RideTelemetry(RidePhase.PAUSED)).getString("ride_state"))
    }

    @Test
    fun `fields the Karoo is not reporting are left out rather than sent as null`() {
        val payload = payloadOf(RideTelemetry(RidePhase.RECORDING))

        assertFalse(payload.has("elapsed_seconds"))
        assertFalse(payload.has("distance_m"))
        assertFalse(payload.has("speed_mps"))
        assertFalse(payload.has("distance_to_destination_m"))
        assertFalse(payload.has("eta_seconds"))
    }

    @Test
    fun `a ride without an active route reports no destination at all`() {
        val payload = payloadOf(RideTelemetry(RidePhase.RECORDING, distanceMeters = 1_000.0))

        assertFalse(payload.has("distance_to_destination_m"))
        assertFalse(payload.has("eta_seconds"))
    }

    @Test
    fun `a destination without an estimate still reports the distance to go`() {
        val payload = payloadOf(RideTelemetry(RidePhase.RECORDING, destination = Destination(8_400.0, null)))

        assertEquals(8_400.0, payload.getDouble("distance_to_destination_m"), 0.001)
        assertFalse(payload.has("eta_seconds"))
    }

    private fun payloadOf(telemetry: RideTelemetry) = JSONObject(rideTelemetryPayload(telemetry, SENT_AT_EPOCH_SECONDS))

    private companion object {
        const val SENT_AT_EPOCH_SECONDS = 1_700_000_000L
    }
}
