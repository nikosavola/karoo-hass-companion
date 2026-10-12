package com.karoohass.telemetry

import com.karoohass.network.TransportException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RideTelemetryPublisherTest {
    private var wallMillis = 0L
    private var elapsedMillis = 0L
    private var enabled = true
    private val published = mutableListOf<String>()

    @Test
    fun `a ride is published on the cadence rather than on every update`() {
        publish(listOf(0L to recording(0), 10_000L to recording(10), 20_000L to recording(20), 30_000L to recording(30)))

        assertEquals(2, published.size)
        assertEquals(0L, JSONObject(published.first()).getLong("elapsed_seconds"))
        assertEquals(30L, JSONObject(published.last()).getLong("elapsed_seconds"))
    }

    @Test
    fun `a published document describes the ride as the Karoo reported it`() {
        publish(listOf(0L to recording(0)))

        val payload = JSONObject(published.single())
        assertEquals("recording", payload.getString("ride_state"))
        assertEquals("1970-01-01T00:00:00Z", payload.getString("sent_at"))
    }

    @Test
    fun `a ride state change is published when it happens`() {
        publish(listOf(0L to recording(0), 5_000L to RideTelemetry(RidePhase.PAUSED, elapsedSeconds = 5)))

        assertEquals(2, published.size)
        assertEquals("paused", JSONObject(published.last()).getString("ride_state"))
    }

    @Test
    fun `the end of a ride is published and then nothing more`() {
        publish(
            listOf(
                0L to recording(0),
                60_000L to RideTelemetry(RidePhase.IDLE, elapsedSeconds = 60),
                90_000L to RideTelemetry(RidePhase.IDLE, elapsedSeconds = 90),
            ),
        )

        assertEquals(2, published.size)
        assertEquals("idle", JSONObject(published.last()).getString("ride_state"))
    }

    @Test
    fun `nothing is published while the rider has telemetry switched off`() {
        enabled = false

        publish(listOf(0L to recording(0), 60_000L to recording(60)))

        assertTrue(published.isEmpty())
    }

    @Test
    fun `switching telemetry on mid-ride publishes promptly`() =
        runBlocking {
            enabled = false
            publisher(
                flow {
                    elapsedMillis = 0
                    emit(recording(0))
                    enabled = true
                    elapsedMillis = 10_000
                    wallMillis = 10_000
                    emit(recording(10))
                },
            ).run()

            assertEquals(1, published.size)
            assertEquals(10L, JSONObject(published.single()).getLong("elapsed_seconds"))
        }

    @Test
    fun `a failed publish does not stop the ride`() {
        var firstAttempt = true

        publish(
            updates = listOf(0L to recording(0), 30_000L to recording(30)),
            sink =
                TelemetrySink { payload ->
                    if (firstAttempt) {
                        firstAttempt = false
                        throw TransportException.Failure("Wi-Fi connection is required")
                    }
                    published += payload
                    true
                },
        )

        assertEquals(1, published.size)
        assertEquals(30L, JSONObject(published.single()).getLong("elapsed_seconds"))
    }

    @Test
    fun `a cancelled collector stays cancelled`() {
        val failure = CancellationException("the service went away")
        val sink = TelemetrySink { throw failure }

        val thrown =
            assertThrows(CancellationException::class.java) {
                publish(updates = listOf(0L to recording(0)), sink = sink)
            }

        assertSame(failure, thrown)
    }

    @Test
    fun `a wall clock correction does not change the cadence`() =
        runBlocking {
            publisher(
                flow {
                    elapsedMillis = 0
                    wallMillis = 1_000_000
                    emit(recording(0))
                    elapsedMillis = 30_000
                    // The Karoo corrects its clock backwards mid-ride.
                    wallMillis = 400_000
                    emit(recording(30))
                },
            ).run()

            assertEquals(2, published.size)
            // The document still dates itself from the wall clock.
            assertEquals("1970-01-01T00:06:40Z", JSONObject(published.last()).getString("sent_at"))
        }

    @Test
    fun `a ride ending is attempted again, and a ride update is not`() {
        val attempted = mutableListOf<String>()

        publish(
            updates = listOf(0L to recording(0), 60_000L to RideTelemetry(RidePhase.IDLE, elapsedSeconds = 60)),
            sink =
                TelemetrySink { payload ->
                    val state = JSONObject(payload).getString("ride_state")
                    attempted += state
                    val delivered = state == "idle" && attempted.count { it == "idle" } == 2
                    if (delivered) published += payload
                    delivered
                },
        )

        // The ride update was offered once and dropped; the ride ending was not given up on.
        assertEquals(1, attempted.count { it == "recording" })
        assertEquals(2, attempted.count { it == "idle" })
        assertEquals(1, published.size)
        assertEquals("idle", JSONObject(published.single()).getString("ride_state"))
    }

    @Test
    fun `an unaccepted ride ending is given up on rather than retried for the rest of the day`() {
        val attempted = mutableListOf<String>()

        publish(
            updates =
                listOf(0L to recording(0)) +
                    (1..10).map { minute -> minute * 60_000L to RideTelemetry(RidePhase.IDLE, elapsedSeconds = minute * 60L) },
            sink =
                TelemetrySink { payload ->
                    attempted += JSONObject(payload).getString("ride_state")
                    false
                },
        )

        // Four endings, three attempts each, spread over the ride ending rather than one
        // attempt for every idle update the Karoo keeps reporting.
        assertEquals(3 * 4, attempted.count { it == "idle" })
        assertEquals(1, attempted.count { it == "recording" })
    }

    @Test
    fun `a ride ending Home Assistant did not take is offered again`() =
        runBlocking {
            var homeAssistantIsBack = false

            publisher(
                flow {
                    elapsedMillis = 0
                    emit(recording(0))
                    elapsedMillis = 60_000
                    emit(RideTelemetry(RidePhase.IDLE, elapsedSeconds = 60))
                    // Home Assistant becomes reachable again before the next ride update.
                    homeAssistantIsBack = true
                    elapsedMillis = 120_000
                    emit(RideTelemetry(RidePhase.IDLE, elapsedSeconds = 60))
                },
                sink =
                    TelemetrySink { payload ->
                        if (homeAssistantIsBack) published += payload
                        homeAssistantIsBack
                    },
            ).run()

            assertEquals(1, published.size)
            assertEquals("idle", JSONObject(published.single()).getString("ride_state"))
        }

    @Test
    fun `only a document Home Assistant received is remembered`() {
        val remembered = mutableListOf<RidePhase>()
        var attempt = 0

        publish(
            updates = listOf(0L to recording(0), 60_000L to RideTelemetry(RidePhase.IDLE, elapsedSeconds = 60)),
            sink =
                TelemetrySink { payload ->
                    attempt += 1
                    if (attempt == 2) {
                        published += payload
                        true
                    } else {
                        false
                    }
                },
            onPublished = { phase -> remembered += phase },
        )

        assertEquals(listOf(RidePhase.IDLE), remembered)
    }

    /** Emits each update at the time given with it, then lets the publisher finish. */
    private fun publish(
        updates: List<Pair<Long, RideTelemetry>>,
        sink: TelemetrySink =
            TelemetrySink { payload ->
                published += payload
                true
            },
        onPublished: (RidePhase) -> Unit = {},
    ) = runBlocking {
        publisher(
            flow {
                updates.forEach { (timeMillis, snapshot) ->
                    elapsedMillis = timeMillis
                    wallMillis = timeMillis
                    emit(snapshot)
                }
            },
            sink,
            onPublished,
        ).run()
    }

    private fun publisher(
        telemetry: Flow<RideTelemetry>,
        sink: TelemetrySink =
            TelemetrySink { payload ->
                published += payload
                true
            },
        onPublished: (RidePhase) -> Unit = {},
    ) = RideTelemetryPublisher(
        telemetry = telemetry,
        enabled = { enabled },
        sink = sink,
        clock = { wallMillis },
        elapsedMillis = { elapsedMillis },
        retryDelayMillis = 0,
        onPublished = onPublished,
    )

    private companion object {
        fun recording(elapsedSeconds: Long) = RideTelemetry(RidePhase.RECORDING, elapsedSeconds = elapsedSeconds)
    }
}
