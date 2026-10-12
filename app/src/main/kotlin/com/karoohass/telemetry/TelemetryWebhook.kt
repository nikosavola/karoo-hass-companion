package com.karoohass.telemetry

import android.util.Log
import com.karoohass.network.HttpRequest
import com.karoohass.network.HttpTransport
import java.net.URI

/**
 * Posts ride telemetry to the webhook the rider created in their Home Assistant.
 *
 * A Home Assistant webhook needs no credentials, so the request carries no
 * access token; the webhook path is the only thing authorizing it.
 */
internal class TelemetryWebhook(
    private val origin: () -> String?,
    private val webhookId: () -> String?,
    private val transport: HttpTransport,
) {
    /**
     * Delivers one document. Returns whether Home Assistant accepted it, and leaves
     * transport failures to the caller, so that a single bad publish cannot decide
     * the fate of the whole ride.
     */
    suspend fun publish(payload: String): Boolean {
        // A Home Assistant that refuses a document says why in its status code, and that code
        // is the difference between a wrong webhook id and a webhook that is switched off. The
        // URL is never logged, because the URL is the secret.
        val base =
            origin() ?: run {
                Log.i(TELEMETRY_TAG, "no Home Assistant address configured")
                return false
            }
        val id =
            webhookId() ?: run {
                Log.i(TELEMETRY_TAG, "no webhook id configured")
                return false
            }
        val response =
            transport.execute(
                HttpRequest(
                    method = "POST",
                    url = "$base/api/webhook/$id",
                    headers = mapOf("Content-Type" to "application/json"),
                    body = payload.toByteArray(Charsets.UTF_8),
                ),
            )
        if (response.error != null) {
            Log.i(TELEMETRY_TAG, "webhook request failed")
            return false
        }
        if (response.code !in 200..299) {
            Log.i(TELEMETRY_TAG, "webhook answered HTTP ${response.code}")
            return false
        }
        return true
    }
}

/**
 * Reads the webhook id out of what the rider pasted.
 *
 * Accepts the id on its own or a full Home Assistant webhook URL, and rejects
 * anything that would not be a single path segment on their instance.
 */
internal fun normalizeWebhookId(raw: String): String? {
    val value = raw.trim()
    val candidate =
        if (value.contains("://")) {
            (runCatching { URI(value) }.getOrNull()?.takeIf { it.host != null }?.path ?: return null).substringAfterLast('/')
        } else {
            value
        }
    return candidate.takeIf {
        it.isNotEmpty() &&
            it.length <= MAX_WEBHOOK_ID_LENGTH &&
            it.all(::isWebhookIdCharacter) &&
            // An id of only dots reads as a path traversal step once a server normalises
            // the URL, and would address something other than the rider's webhook.
            it.any { character -> character != '.' }
    }
}

/**
 * Characters Home Assistant's own generated ids use.
 *
 * `isLetterOrDigit` would also accept non-ASCII letters, which a URL path cannot carry
 * unencoded: such an id would build a request that fails at the transport, far away from
 * the field the rider pasted it into. Rejecting it here reports the real problem instead.
 */
private fun isWebhookIdCharacter(character: Char) =
    character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' || character in "-_."

private const val MAX_WEBHOOK_ID_LENGTH = 128
