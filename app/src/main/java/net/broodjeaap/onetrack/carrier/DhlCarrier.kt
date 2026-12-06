package net.broodjeaap.onetrack.carrier

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingEvent
import net.broodjeaap.onetrack.web.Wanted
import net.broodjeaap.onetrack.web.WebCapture

@Serializable
internal data class DhlParcel(val barcode: String? = null, val view: DhlView? = null, val deliveredAt: String? = null)

@Serializable
internal data class DhlView(
    val phases: List<DhlPhase> = emptyList(),
    val deliveryMomentView: DhlDeliveryMoment? = null,
)

@Serializable
internal data class DhlPhase(val phase: String? = null, val events: List<DhlEvent> = emptyList())

@Serializable
internal data class DhlEvent(val timestamp: String? = null, val key: String? = null)

@Serializable
internal data class DhlDeliveryMoment(val intervalIndication: DhlInterval? = null, val momentIndication: JsonElement? = null)

@Serializable
internal data class DhlInterval(val start: String? = null, val end: String? = null)

/** The page's own status-text table; only the per-event texts are used. */
@Serializable
internal data class DhlTranslations(val events: DhlEventTexts? = null)

@Serializable
internal data class DhlEventTexts(val status: Map<String, String> = emptyMap())

private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/** "PARCEL_SORTED_AT_HUB" -> "Parcel sorted at hub", for keys missing from the translations. */
private fun humanize(key: String) = key.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

/**
 * Parses the `receiver-parcel-api/track-trace` response (a list of parcels) with the page's
 * `translations/<locale>.json` for the event texts.
 */
internal fun parseDhl(body: String, translationsBody: String, barcode: String): TrackUpdate {
    val parcels = try {
        json.decodeFromString<List<DhlParcel>>(body)
    } catch (e: IllegalArgumentException) { // includes SerializationException; also the {"key":"ParcelNotFound…"} object
        if ("ParcelNotFound" in body) error("DHL: shipment not found") else error("DHL: unexpected response")
    }
    val parcel = parcels.firstOrNull { it.barcode.equals(barcode, ignoreCase = true) } ?: parcels.firstOrNull()
        ?: error("DHL: shipment not found")
    val view = parcel.view ?: error("DHL: unexpected response")
    val texts = try {
        json.decodeFromString<DhlTranslations>(translationsBody).events?.status.orEmpty()
    } catch (e: IllegalArgumentException) {
        emptyMap()
    }

    // Phases come newest first, each with its events newest first.
    val events = view.phases.flatMap { it.events }.mapNotNull { e ->
        if (e.timestamp != null && e.key != null) TrackingEvent(e.timestamp, texts[e.key] ?: humanize(e.key)) else null
    }
    val status = if (parcel.deliveredAt != null) {
        ParcelStatus.DELIVERED
    } else {
        when (view.phases.firstOrNull { it.events.isNotEmpty() }?.phase) {
            "DATA_RECEIVED" -> ParcelStatus.PRE_TRANSIT
            "UNDERWAY" -> ParcelStatus.IN_TRANSIT
            "IN_DELIVERY" -> ParcelStatus.OUT_FOR_DELIVERY
            "DELIVERED" -> ParcelStatus.DELIVERED
            else -> ParcelStatus.UNKNOWN
        }
    }
    val delivered = status == ParcelStatus.DELIVERED
    val moment = view.deliveryMomentView
    return TrackUpdate(
        status = status,
        statusText = events.firstOrNull()?.description ?: if (delivered) "Bezorgd" else "Onbekend",
        etaStart = if (delivered) null else moment?.intervalIndication?.start ?: (moment?.momentIndication as? JsonPrimitive)?.content,
        etaEnd = if (delivered) null else moment?.intervalIndication?.end,
        events = events,
    )
}

@Serializable
internal data class DhlIncoming(val parcels: List<DhlIncomingParcel>? = null)

@Serializable
internal data class DhlIncomingParcel(
    val barcode: String? = null,
    val status: String? = null,
    val category: String? = null,
    val receiver: DhlParty? = null,
    val sender: DhlParty? = null,
)

@Serializable
internal data class DhlParty(val name: String? = null, val address: DhlAddress? = null)

@Serializable
internal data class DhlAddress(val postalCode: String? = null)

/** Parses the logged-in `receiver-parcel-api/parcels?tab=incoming` response. */
internal fun parseDhlAccount(body: String): List<AccountParcel> {
    val parcels = try {
        json.decodeFromString<DhlIncoming>(body)
    } catch (e: IllegalArgumentException) { // includes SerializationException
        error("DHL: unexpected account response")
    }.parcels ?: error("DHL: unexpected account response")

    return parcels.filter { it.status != "DELIVERED" && it.category != "DELIVERED" }.mapNotNull { p ->
        val barcode = p.barcode ?: return@mapNotNull null
        AccountParcel(
            trackingCode = barcode.uppercase(),
            postcode = p.receiver?.address?.postalCode?.replace(" ", "")?.uppercase(),
            label = p.sender?.name,
        )
    }
}

/** DHL eCommerce Netherlands (formerly DHL Parcel NL), via its public track & trace page. */
class DhlCarrier(private val webCapture: WebCapture) : Carrier {
    override val id = "dhl"
    override val displayName = "DHL"
    override val needsPostcode = true // without it the page shows only a summary
    override val brandColor = Color(0xFFD40511) // DHL red; their yellow is unreadable on light cards

    override val accountUrl = "https://my.dhlecommerce.nl/portal/shipments/incoming"
    override val logoutUrl = "https://my.dhlecommerce.nl/api/user/logout"

    override suspend fun track(trackingCode: String, postcode: String?): TrackUpdate {
        requireNotNull(postcode) { "DHL needs a postcode" }
        val (body, translations) = webCapture.capture(
            pageUrl = "https://my.dhlecommerce.nl/home/tracktrace/$trackingCode/$postcode",
            origin = ORIGIN,
            wanted = listOf(
                Wanted(Regex("""/track-trace\?key=""")),
                Wanted(Regex("""/translations/[a-z]{2}_[A-Z]{2}\.json""")),
            ),
        )
        return try {
            parseDhl(body, translations, trackingCode)
        } catch (e: IllegalStateException) {
            Log.w("OneTrack", "DHL body: ${body.take(2000)}")
            throw e
        }
    }

    override suspend fun fetchAccountParcels(): List<AccountParcel> {
        val (body) = webCapture.capture(
            pageUrl = accountUrl,
            origin = ORIGIN,
            wanted = listOf(Wanted(Regex("""/receiver-parcel-api/parcels\?tab=incoming"""))),
            loggedOutUrl = Regex("""^https://my\.dhlecommerce\.nl/account/sign-in"""),
            timeoutMillis = 45_000,
        )
        return try {
            parseDhlAccount(body)
        } catch (e: IllegalStateException) {
            Log.w("OneTrack", "DHL account body: ${body.take(2000)}")
            throw e
        }
    }

    private companion object {
        const val ORIGIN = "https://my.dhlecommerce.nl"
    }
}
