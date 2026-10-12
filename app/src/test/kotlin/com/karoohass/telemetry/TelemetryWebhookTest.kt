package com.karoohass.telemetry

import com.karoohass.network.HttpRequest
import com.karoohass.network.HttpResponse
import com.karoohass.network.HttpTransport
import com.karoohass.network.TransportException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryWebhookTest {
    private val requests = mutableListOf<HttpRequest>()

    @Test
    fun `a ride is posted to the configured webhook without credentials`() =
        runBlocking {
            webhook().publish("""{"ride_state":"recording"}""")

            val request = requests.single()
            assertEquals("POST", request.method)
            assertEquals("https://home.example:8123/api/webhook/karoo-ride", request.url)
            assertEquals("application/json", request.headers["Content-Type"])
            assertNull(request.headers["Authorization"])
            assertEquals("""{"ride_state":"recording"}""", request.body?.toString(Charsets.UTF_8))
        }

    @Test
    fun `a post Home Assistant accepts is delivered`() =
        runBlocking {
            assertTrue(webhook().publish("{}"))
        }

    @Test
    fun `a post Home Assistant rejects is not delivered`() =
        runBlocking {
            assertFalse(webhook(response = HttpResponse(400, emptyMap(), null)).publish("{}"))

            assertEquals(1, requests.size)
        }

    @Test
    fun `a post that never reached Home Assistant is not delivered`() =
        runBlocking {
            assertFalse(webhook(response = HttpResponse(200, emptyMap(), null, error = "No route to host")).publish("{}"))
        }

    @Test
    fun `a transport failure reaches the caller`() {
        val failing =
            object : HttpTransport {
                override suspend fun execute(request: HttpRequest): HttpResponse = throw TransportException.Failure("Wi-Fi connection is required")
            }
        val webhook = TelemetryWebhook({ "https://home.example:8123" }, { "karoo-ride" }, failing)

        assertThrows(TransportException::class.java) { runBlocking { webhook.publish("{}") } }
    }

    @Test
    fun `nothing is posted without an origin or a webhook path`() =
        runBlocking {
            webhook(origin = null).publish("{}")
            webhook(id = null).publish("{}")

            assertTrue(requests.isEmpty())
        }

    @Test
    fun `the webhook url a rider copies from Home Assistant becomes a path`() {
        assertEquals("karoo-ride", normalizeWebhookId("https://home.example:8123/api/webhook/karoo-ride"))
    }

    @Test
    fun `surrounding whitespace does not change a webhook id`() {
        assertEquals("karoo-ride", normalizeWebhookId("  karoo-ride\n"))
    }

    @Test
    fun `an unusable webhook id is rejected`() {
        assertNull(normalizeWebhookId(""))
        assertNull(normalizeWebhookId("https://home.example:8123/api/webhook/"))
        assertNull(normalizeWebhookId("karoo ride"))
        assertNull(normalizeWebhookId("karoo/ride"))
        assertNull(normalizeWebhookId("karoo?token=1"))
        assertNull(normalizeWebhookId("."))
        assertNull(normalizeWebhookId(".."))
        assertNull(normalizeWebhookId("..."))
    }

    @Test
    fun `a webhook id a url path cannot carry is rejected rather than posted`() {
        // A non-ASCII id would build a URL the transport cannot send, and the rider would
        // see a silent failure instead of a rejected field.
        assertNull(normalizeWebhookId("karoo-rïde"))
        assertNull(normalizeWebhookId("поездка"))
        assertNull(normalizeWebhookId("karoo%20ride"))
    }

    @Test
    fun `an overlong webhook id is rejected`() {
        assertNull(normalizeWebhookId("a".repeat(129)))
        assertEquals("a".repeat(128), normalizeWebhookId("a".repeat(128)))
    }

    private fun webhook(
        response: HttpResponse = HttpResponse(200, emptyMap(), EMPTY_JSON),
        origin: String? = "https://home.example:8123",
        id: String? = "karoo-ride",
    ) = TelemetryWebhook(
        origin = { origin },
        webhookId = { id },
        transport =
            object : HttpTransport {
                override suspend fun execute(request: HttpRequest): HttpResponse {
                    requests += request
                    return response
                }
            },
    )

    private companion object {
        val EMPTY_JSON = "{}".toByteArray()
    }
}
