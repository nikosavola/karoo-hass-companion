package com.karoohass.telemetry

import android.content.Context
import android.util.Log
import com.karoohass.core.AppSettings
import com.karoohass.core.SettingsStore
import com.karoohass.network.DirectWifiTransport
import com.karoohass.network.KarooTransport
import com.karoohass.network.PolicyTransport
import com.karoohass.security.RideTelemetryWebhookStore
import io.hammerhead.karooext.KarooSystemService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Publishes ride telemetry for as long as the app's Karoo extension service runs.
 *
 * The Karoo keeps that service alive through a ride, so telemetry keeps working while
 * the rider is on the Karoo's own ride screens rather than inside this app's screens.
 */
internal class RideTelemetryRunner(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    /** The rider's saved settings, kept current for the publisher and the transport policy. */
    private val currentSettings = MutableStateFlow(AppSettings())
    private val settings = SettingsStore(appContext)
    private val webhookStore = RideTelemetryWebhookStore(appContext)
    private val stateStore = TelemetryStateStore(appContext)
    private val karooTransport = KarooTransport(appContext)
    private val policyTransport =
        PolicyTransport({ currentSettings.value.connectionPolicy }, DirectWifiTransport(appContext), karooTransport)

    private var ride: Job? = null

    fun start() {
        Log.i(TELEMETRY_TAG, "telemetry runner started")
        scope.launch { settings.settings.collect { currentSettings.value = it } }
        scope.launch {
            // Nothing is worth reading off the Karoo, or holding its system service open for,
            // while the rider has telemetry switched off.
            currentSettings.map { it.rideTelemetryEnabled }.distinctUntilChanged().collect { enabled ->
                if (enabled) startRideTelemetry() else stopRideTelemetry()
            }
        }
    }

    fun stop() {
        Log.i(TELEMETRY_TAG, "telemetry runner stopped")
        ride?.cancel()
        ride = null
        // The transport binds the Karoo system on its first request, which shares the
        // service's lifetime rather than the ride's.
        karooTransport.disconnect()
    }

    private fun startRideTelemetry() {
        if (ride?.isActive == true) return
        Log.i(TELEMETRY_TAG, "telemetry switched on")
        ride =
            scope.launch {
                while (isActive) {
                    try {
                        publishOneRide()
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (exception: Exception) {
                        // The Karoo system's own binder calls can throw. Subscribing again
                        // below is the retry; letting this escape would end telemetry for
                        // the rest of the ride.
                        Log.i(TELEMETRY_TAG, "ride reading failed: ${exception.javaClass.simpleName}")
                    }
                    // The snapshots end when the Karoo stops reporting the ride state, and the
                    // Karoo system never adds that consumer back on its own. Subscribe again,
                    // so a ride that outlasts the loss still reports the rest of itself.
                    delay(RESUBSCRIBE_DELAY_MILLIS)
                }
            }
    }

    /** Publishes one ride until the Karoo stops reporting its ride state. */
    private suspend fun publishOneRide() {
        val karooSystem = KarooSystemService(appContext)
        Log.i(TELEMETRY_TAG, "reading the ride")
        karooSystem.connect()
        try {
            publisher(karooSystem).run()
        } finally {
            // Unbinding a connection the Karoo system refused to make throws, and this runs
            // in a cancelled coroutine, where that would take the process with it.
            runCatching { karooSystem.disconnect() }
        }
    }

    private fun stopRideTelemetry() {
        // Nothing to switch off before the settings have been read, and telemetry starts
        // off, so an unconditional log here would report a switch-off that never happened.
        if (ride == null) return
        Log.i(TELEMETRY_TAG, "telemetry switched off")
        ride?.cancel()
        ride = null
    }

    private fun publisher(karooSystem: KarooSystemService): RideTelemetryPublisher {
        val webhook =
            TelemetryWebhook(
                origin = { currentSettings.value.origin },
                webhookId = { runCatching { webhookStore.load() }.getOrNull() },
                transport = policyTransport,
            )
        return RideTelemetryPublisher(
            telemetry = KarooRideSource(karooSystem).telemetry(),
            enabled = { currentSettings.value.rideTelemetryEnabled },
            sink = TelemetrySink { payload -> webhook.publish(payload) },
            schedule = RideTelemetrySchedule(initialPhase = stateStore.loadUnfinishedRide()),
            onPublished = ::rememberPublished,
        )
    }

    /**
     * Home Assistant has been told about this ride phase, so a restart can still end a
     * ride that was reported as running.
     */
    private fun rememberPublished(phase: RidePhase) {
        if (phase == RidePhase.IDLE) stateStore.clearUnfinishedRide() else stateStore.saveUnfinishedRide(phase)
    }
}

/**
 * One tag for the whole feature, so a rider's ride can be read back over adb with
 * `adb logcat -s KarooHassTelemetry`. Never log the webhook id, which the log
 * cannot be unshared once it leaves the Karoo.
 */
internal const val TELEMETRY_TAG = "KarooHassTelemetry"

/** How long to wait before subscribing to the ride again after losing its ride state. */
private const val RESUBSCRIBE_DELAY_MILLIS = 5_000L
