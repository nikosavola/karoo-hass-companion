package com.karoohass.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RideTelemetryScheduleTest {
    private val schedule = RideTelemetrySchedule(publishIntervalMillis = 30_000)

    @Test
    fun `the first active update is published straight away`() {
        val snapshot = recording()

        assertSame(snapshot, schedule.documentFor(snapshot, nowMillis = 0))
    }

    @Test
    fun `updates inside the interval are dropped`() {
        schedule.documentFor(recording(elapsedSeconds = 0), nowMillis = 0)

        assertNull(schedule.documentFor(recording(elapsedSeconds = 1), nowMillis = 1_000))
        assertNull(schedule.documentFor(recording(elapsedSeconds = 29), nowMillis = 29_000))
    }

    @Test
    fun `an update once the interval has passed is published`() {
        schedule.documentFor(recording(elapsedSeconds = 0), nowMillis = 0)

        assertEquals(recording(elapsedSeconds = 30), schedule.documentFor(recording(elapsedSeconds = 30), nowMillis = 30_000))
    }

    @Test
    fun `a ride state change is published without waiting for the interval`() {
        schedule.documentFor(recording(elapsedSeconds = 0), nowMillis = 0)

        assertEquals(RideTelemetry(RidePhase.PAUSED), schedule.documentFor(RideTelemetry(RidePhase.PAUSED), nowMillis = 1_000))
        assertEquals(recording(), schedule.documentFor(recording(), nowMillis = 2_000))
    }

    @Test
    fun `a ride that has not started is never published`() {
        assertNull(schedule.documentFor(RideTelemetry(RidePhase.IDLE), nowMillis = 0))
        assertNull(schedule.documentFor(RideTelemetry(RidePhase.IDLE), nowMillis = 60_000))
    }

    @Test
    fun `a finished ride is published once and then left alone`() {
        schedule.documentFor(recording(), nowMillis = 0)

        assertEquals(RideTelemetry(RidePhase.IDLE), schedule.documentFor(RideTelemetry(RidePhase.IDLE), nowMillis = 10_000))
        assertNull(schedule.documentFor(RideTelemetry(RidePhase.IDLE, elapsedSeconds = 700), nowMillis = 70_000))
    }

    @Test
    fun `a ride started after a finished one is published straight away`() {
        schedule.documentFor(recording(), nowMillis = 0)
        schedule.documentFor(RideTelemetry(RidePhase.IDLE), nowMillis = 10_000)
        val snapshot = recording()

        assertSame(snapshot, schedule.documentFor(snapshot, nowMillis = 11_000))
    }

    @Test
    fun `a reset cadence publishes the next update straight away`() {
        schedule.documentFor(recording(elapsedSeconds = 0), nowMillis = 0)
        schedule.reset()

        assertEquals(recording(elapsedSeconds = 1), schedule.documentFor(recording(elapsedSeconds = 1), nowMillis = 1_000))
    }

    @Test
    fun `a ride that ends after the service restarted is still published`() {
        val restarted = RideTelemetrySchedule(initialPhase = RidePhase.RECORDING)

        assertEquals(RideTelemetry(RidePhase.IDLE), restarted.documentFor(RideTelemetry(RidePhase.IDLE), nowMillis = 0))
    }

    @Test
    fun `a restarted ride is published again rather than held back by the cadence`() {
        val restarted = RideTelemetrySchedule(initialPhase = RidePhase.RECORDING)
        val snapshot = recording()

        assertSame(snapshot, restarted.documentFor(snapshot, nowMillis = 0))
    }

    @Test
    fun `a schedule that knows a ride already ended publishes nothing for an idle ride`() {
        val restarted = RideTelemetrySchedule(initialPhase = RidePhase.IDLE)

        assertNull(restarted.documentFor(RideTelemetry(RidePhase.IDLE), nowMillis = 0))
    }

    @Test
    fun `a ride ending Home Assistant did not take is offered again`() {
        val ending = RideTelemetry(RidePhase.IDLE)
        schedule.documentFor(recording(), nowMillis = 0)

        assertEquals(ending, schedule.documentFor(ending, nowMillis = 10_000, rideEndingStillNeeded = true))
        assertEquals(ending, schedule.documentFor(ending, nowMillis = 40_000, rideEndingStillNeeded = true))
        assertNull(schedule.documentFor(ending, nowMillis = 70_000, rideEndingStillNeeded = false))
    }

    @Test
    fun `an ending offered again waits for the interval and is not pushed back by idle updates`() {
        val ending = RideTelemetry(RidePhase.IDLE)
        schedule.documentFor(recording(), nowMillis = 0)
        schedule.documentFor(ending, nowMillis = 10_000, rideEndingStillNeeded = true)

        // The Karoo reports idle updates far faster than the interval. None of them may retry
        // the ending, and none of them may push the next offer out of reach either.
        assertNull(schedule.documentFor(ending, nowMillis = 11_000, rideEndingStillNeeded = true))
        assertNull(schedule.documentFor(ending, nowMillis = 20_000, rideEndingStillNeeded = true))
        assertNull(schedule.documentFor(ending, nowMillis = 39_999, rideEndingStillNeeded = true))
        assertEquals(ending, schedule.documentFor(ending, nowMillis = 40_000, rideEndingStillNeeded = true))
    }

    @Test
    fun `an ending nobody asked to hear again is never repeated`() {
        val ending = RideTelemetry(RidePhase.IDLE)
        schedule.documentFor(recording(), nowMillis = 0)
        schedule.documentFor(ending, nowMillis = 10_000)

        assertNull(schedule.documentFor(ending, nowMillis = 100_000))
    }

    private fun recording(elapsedSeconds: Long = 0) = RideTelemetry(RidePhase.RECORDING, elapsedSeconds = elapsedSeconds)
}
