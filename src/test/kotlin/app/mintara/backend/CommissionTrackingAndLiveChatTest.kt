package app.mintara.backend

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CommissionTrackingAndLiveChatTest {
    private val secret = "0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun requiresEmailDispatchesTrackingUrlAndSyncsTwoWayLiveChatAndStatus() = testApplication {
        val store = TenantIsolatedStore()
        store.registerToken("tok-maker", "tenant-maker")
        val sentEmails = mutableListOf<Triple<String, String, String>>()

        application {
            configureMintaraBackend(
                config = BackendConfig(jwtSecret = secret, webhookSigningSecret = null),
                store = store,
                transactionalMailer = { to, subj, _, html -> sentEmails += Triple(to, subj, html.orEmpty()) },
            )
        }

        val linkResp = client.post("/api/v1/public-links") {
            header(HttpHeaders.Authorization, "Bearer tok-maker")
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(CreatePublicLinkRequest(title = "Art & Props")))
        }
        val created = Json.decodeFromString<CreatePublicLinkResponse>(linkResp.bodyAsText())

        // Non-email contact is rejected
        val invalidEmailResp = client.post("/public/r/${created.rawToken}/submit") {
            contentType(ContentType.Application.Json)
            setBody(
                Json.encodeToString(
                    CustomerSubmissionRequest(
                        customerName = "Lina",
                        customerContact = "@lina_discord",
                        requestedItem = "Helmet Prop",
                        desiredMaterial = "PETG",
                        desiredColor = "Black",
                        privacyAccepted = true,
                    ),
                ),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, invalidEmailResp.status)

        // Valid email sends private tracking & chat URL
        val submitResp = client.post("/public/r/${created.rawToken}/submit") {
            contentType(ContentType.Application.Json)
            setBody(
                Json.encodeToString(
                    CustomerSubmissionRequest(
                        customerName = "Lina",
                        customerContact = "lina@example.com",
                        requestedItem = "Helmet Prop",
                        desiredMaterial = "PETG",
                        desiredColor = "Black",
                        notes = "Need by next month!",
                        budgetMinor = 15000L,
                        currencyCode = "EUR",
                        privacyAccepted = true,
                    ),
                ),
            )
        }
        assertEquals(HttpStatusCode.Created, submitResp.status)
        val receipt = Json.decodeFromString<SubmissionReceiptResponse>(submitResp.bodyAsText())
        assertTrue(receipt.trackingPath.startsWith("/public/c/"))
        assertEquals("lina@example.com", sentEmails.single().first)
        assertTrue(sentEmails.single().third.contains(receipt.trackingPath))

        val html = client.get(receipt.trackingPath) { header(HttpHeaders.Accept, "text/html") }
        assertEquals(HttpStatusCode.OK, html.status)
        assertTrue(html.bodyAsText().contains("Mintara Order"))

        // Commissioner sends message on web page
        assertEquals(
            HttpStatusCode.Created,
            client.post("${receipt.trackingPath}/messages") {
                contentType(ContentType.Application.Json)
                setBody("""{"body":"Can we make the visor glossy?"}""")
            }.status,
        )

        // Maker replies & updates status from mobile app
        assertEquals(
            HttpStatusCode.Created,
            client.post("/api/v1/commissions/web-${receipt.submissionId}/messages") {
                header(HttpHeaders.Authorization, "Bearer tok-maker")
                contentType(ContentType.Application.Json)
                setBody("""{"senderRole":"MAKER","body":"Glossy visor confirmed!","messageId":"msg-maker-1"}""")
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.patch("/api/v1/commissions/web-${receipt.submissionId}/status") {
                header(HttpHeaders.Authorization, "Bearer tok-maker")
                contentType(ContentType.Application.Json)
                setBody("""{"status":"ACCEPTED","quotedPriceMinor":16500}""")
            }.status,
        )

        val state = Json.decodeFromString<PublicCommissionTrackStateDto>(
            client.get("${receipt.trackingPath}/state").bodyAsText(),
        )
        assertEquals("ACCEPTED", state.status)
        assertEquals(16500L, state.quotedPriceMinor)
        assertEquals(3, state.messages.size)
    }
}
