package com.karoohass.telemetry

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The document a rider's Home Assistant webhook receives.
 *
 * Fields the Karoo is not reporting are left out rather than sent as nulls, so
 * an automation can tell "no route" from "zero metres to go".
 */
internal fun rideTelemetryPayload(
    telemetry: RideTelemetry,
    sentAtEpochSeconds: Long,
): String =
    JSONObject().apply {
        put("ride_state", telemetry.phase.name.lowercase(Locale.ROOT))
        telemetry.elapsedSeconds?.let { put("elapsed_seconds", it) }
        telemetry.distanceMeters?.let { put("distance_m", it) }
        telemetry.speedMetersPerSecond?.let { put("speed_mps", it) }
        telemetry.destination?.let { destination ->
            put("distance_to_destination_m", destination.distanceMeters)
            destination.etaSeconds?.let { put("eta_seconds", it) }
        }
        put("sent_at", utcTimestamp(sentAtEpochSeconds))
    }.toString()

/** The Karoo's own clock, in the UTC form Home Assistant templates expect. */
private fun utcTimestamp(epochSeconds: Long): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(epochSeconds * MILLIS_PER_SECOND))

private const val MILLIS_PER_SECOND = 1_000L
