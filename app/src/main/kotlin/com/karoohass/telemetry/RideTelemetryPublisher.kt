package com.karoohass.telemetry

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/** Where a published document goes. */
internal fun interface TelemetrySink {
    /** Delivers one document, and reports whether Home Assistant accepted it. */
    suspend fun publish(payload: String): Boolean
}

/**
 * Publishes ride telemetry while the rider has it switched on.
 *
 * A document that does not reach Home Assistant is dropped: the rider is
 * riding, not watching the app, and the next interval carries fresher data
 * than a replayed document would.
 */
internal class RideTelemetryPublisher(
    private val telemetry: Flow<RideTelemetry>,
    private val enabled: () -> Boolean,
    private val sink: TelemetrySink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
    private val schedule: RideTelemetrySchedule = RideTelemetrySchedule(),
    private val retryDelayMillis: Long = RETRY_DELAY_MILLIS,
    private val onPublished: (RidePhase) -> Unit = {},
) {
    /** Whether Home Assistant has taken the document that ended the last ride. */
    private var rideEndingAccepted = true

    /** How many documents that end a ride have been offered, including the first one. */
    private var rideEndingOffers = 0

    /** Publishes until the collector is cancelled or the flow completes. */
    suspend fun run() {
        telemetry.collect { snapshot ->
            if (!enabled()) {
                schedule.reset()
                rideEndingAccepted = true
                rideEndingOffers = 0
                return@collect
            }
            // A ride ending is worth offering again while Home Assistant has not taken it, but
            // not forever: the rider may leave the Karoo switched on for hours, and nothing
            // later corrects an ending that a later ride does not replace.
            val endingStillNeeded = !rideEndingAccepted && rideEndingOffers < RIDE_ENDING_OFFERS
            // The cadence runs on the monotonic clock; a wall clock correction mid-ride
            // must not stretch or collapse the interval between documents.
            schedule.documentFor(snapshot, elapsedMillis(), endingStillNeeded)?.let { due ->
                val payload = rideTelemetryPayload(due, clock() / MILLIS_PER_SECOND)
                // The document itself is what a device test has to read to check the units the
                // Karoo reports, and it carries ride data rather than anything secret.
                Log.d(TELEMETRY_TAG, payload)
                // Nothing later corrects the document that ends a ride, so it is worth
                // another try. A ride update in progress is dropped instead, because the
                // next interval carries fresher data.
                val attempts = if (due.isActive) 1 else RIDE_ENDING_ATTEMPTS
                val delivered = deliver(payload, attempts)
                if (!due.isActive) {
                    rideEndingAccepted = delivered
                    rideEndingOffers += 1
                }
                Log.i(TELEMETRY_TAG, "${due.phase} document ${if (delivered) "accepted" else "not accepted"}")
                if (delivered) onPublished(due.phase)
            }
        }
    }

    private suspend fun deliver(
        payload: String,
        attempts: Int,
    ): Boolean {
        repeat(attempts) { attempt ->
            if (attemptDelivery(payload)) return true
            if (attempt < attempts - 1) delay(retryDelayMillis)
        }
        return false
    }

    /**
     * The Karoo system's transports can fail in ways the app does not model, such as a
     * binder that died mid-ride. One document that never arrives costs a single update,
     * but an escaping failure would end publishing for the rest of the ride, including
     * the document that tells Home Assistant the ride is over.
     */
    private suspend fun attemptDelivery(payload: String): Boolean =
        try {
            sink.publish(payload)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (exception: Exception) {
            // Dropped. The next interval publishes the ride as it is by then. Only the
            // exception's type is logged: a transport failure can carry the request it
            // failed on, and that request holds the webhook id.
            Log.i(TELEMETRY_TAG, "publish failed: ${exception.javaClass.simpleName}")
            false
        }
}

private const val MILLIS_PER_SECOND = 1_000L
private const val RIDE_ENDING_ATTEMPTS = 3

/** Documents that end a ride, including the first one. Later rides offer their own. */
private const val RIDE_ENDING_OFFERS = 4
private const val RETRY_DELAY_MILLIS = 5_000L
