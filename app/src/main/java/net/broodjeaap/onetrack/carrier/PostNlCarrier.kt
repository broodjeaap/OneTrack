package net.broodjeaap.onetrack.carrier

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingEvent
import net.broodjeaap.onetrack.web.WebCapture
import net.broodjeaap.onetrack.web.Wanted

@Serializable
internal data class PostNlResponse(val colli: Map<String, PostNlCollo> = emptyMap())

@Serializable
internal data class PostNlCollo(
    val barcode: String? = null,
    val isDelivered: Boolean = false,
    val statusPhase: PostNlStatusPhase? = null,
    val eta: PostNlEta? = null,
    val observations: List<PostNlObservation> = emptyList(),
)

@Serializable
internal data class PostNlStatusPhase(val index: Int? = null, val message: String? = null)

@Serializable
internal data class PostNlEta(val start: String? = null, val end: String? = null)

@Serializable
internal data class PostNlObservation(val observationDate: String? = null, val description: String? = null)

private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

internal fun parsePostNl(body: String, barcode: String): TrackUpdate {
    val response = try {
        json.decodeFromString<PostNlResponse>(body)
    } catch (e: IllegalArgumentException) { // includes SerializationException
        error("PostNL: unexpected response")
    }
    val collo = response.colli.entries.firstOrNull { it.key.equals(barcode, ignoreCase = true) }?.value
        ?: response.colli.values.firstOrNull()
        ?: error("PostNL: shipment not found")

    val status = if (collo.isDelivered) {
        ParcelStatus.DELIVERED
    } else {
        when (collo.statusPhase?.index) {
            0 -> ParcelStatus.PRE_TRANSIT
            1, 2 -> ParcelStatus.IN_TRANSIT
            3 -> ParcelStatus.OUT_FOR_DELIVERY
            4 -> ParcelStatus.DELIVERED
            else -> ParcelStatus.UNKNOWN
        }
    }
    val delivered = status == ParcelStatus.DELIVERED
    return TrackUpdate(
        status = status,
        statusText = collo.statusPhase?.message ?: if (delivered) "Bezorgd" else "Onbekend",
        etaStart = if (delivered) null else collo.eta?.start,
        etaEnd = if (delivered) null else collo.eta?.end,
        events = collo.observations.mapNotNull { o ->
            if (o.observationDate != null && o.description != null) TrackingEvent(o.observationDate, o.description) else null
        },
    )
}

@Serializable
internal data class PostNlAccountResponse(val data: PostNlAccountData? = null)

@Serializable
internal data class PostNlAccountData(val trackedShipments: PostNlTrackedShipments? = null)

@Serializable
internal data class PostNlTrackedShipments(val receiverShipments: List<PostNlAccountShipment> = emptyList())

@Serializable
internal data class PostNlAccountShipment(
    val key: String? = null,
    val barcode: String? = null,
    val title: String? = null,
    val delivered: Boolean = false,
)

/** Shipment key as used in `/track-and-trace/{key}` links: BARCODE-COUNTRY-POSTCODE. */
private val accountKeyRegex = Regex("""(.+)-NL-(\d{4}[A-Z]{2})""", RegexOption.IGNORE_CASE)

/** Parses the `trackedShipments` GraphQL response of the "Mijn pakketten" page. */
internal fun parsePostNlAccount(body: String): List<AccountParcel> {
    val shipments = try {
        json.decodeFromString<PostNlAccountResponse>(body)
    } catch (e: IllegalArgumentException) { // includes SerializationException
        error("PostNL: unexpected account response")
    }.data?.trackedShipments?.receiverShipments ?: error("PostNL: unexpected account response")

    return shipments.filter { !it.delivered }.mapNotNull { s ->
        val barcode = s.barcode ?: return@mapNotNull null
        // shortcut: only NL destinations get a postcode; others import but fail tracking (see track()).
        val postcode = s.key?.let { accountKeyRegex.matchEntire(it) }?.groupValues?.get(2)
        AccountParcel(trackingCode = barcode.uppercase(), postcode = postcode?.uppercase(), label = s.title)
    }
}

class PostNlCarrier(private val webCapture: WebCapture) : Carrier {
    override val id = "postnl"
    override val displayName = "PostNL"
    override val needsPostcode = true
    override val brandColor = Color(0xFFED7000) // --postnl-dark-orange on postnl.nl

    override val accountUrl = "https://jouw.postnl.nl/account/nl-NL/mijn-pakketten"

    // What postnl.nl's own user menu opens: ends the login.postnl.nl (Auth0) session the account page logs in with.
    override val logoutUrl =
        "https://login.postnl.nl/oidc/logout?client_id=QialbvFQzamtg1oL3vWQCOQKVmq5tp5k&post_logout_redirect_uri=https%3A%2F%2Fwww.postnl.nl%2Fsignin"

    override suspend fun track(trackingCode: String, postcode: String?): TrackUpdate {
        requireNotNull(postcode) { "PostNL needs a postcode" }
        // shortcut: destination country fixed to NL; add a country field when a non-NL parcel shows up.
        val (body) = webCapture.capture(
            pageUrl = "https://jouw.postnl.nl/track-and-trace/$trackingCode-NL-$postcode",
            origin = ORIGIN,
            wanted = listOf(Wanted(Regex("""/api/trackAndTrace/[^/?]+\?"""))),
        )
        return try {
            parsePostNl(body, trackingCode)
        } catch (e: IllegalStateException) {
            Log.w("OneTrack", "PostNL body: ${body.take(2000)}")
            throw e
        }
    }

    override suspend fun fetchAccountParcels(): List<AccountParcel> {
        val (body) = webCapture.capture(
            pageUrl = accountUrl,
            origin = ORIGIN,
            // The page sends several GraphQL queries to the same URL.
            wanted = listOf(Wanted(Regex("""/account/api/graphql""")) { "\"trackedShipments\"" in it }),
            // Only the login server's page itself: logged-in loads also pass through /triggerlogin briefly.
            loggedOutUrl = Regex("""^https://login\.postnl\.nl/"""),
            timeoutMillis = 45_000,
        )
        return try {
            parsePostNlAccount(body)
        } catch (e: IllegalStateException) {
            Log.w("OneTrack", "PostNL account body: ${body.take(2000)}")
            throw e
        }
    }

    private companion object {
        const val ORIGIN = "https://jouw.postnl.nl"
    }
}
