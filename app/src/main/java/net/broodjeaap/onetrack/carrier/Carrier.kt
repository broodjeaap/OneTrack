package net.broodjeaap.onetrack.carrier

import androidx.compose.ui.graphics.Color
import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingEvent
import net.broodjeaap.onetrack.web.WebCapture

data class TrackUpdate(
    val status: ParcelStatus,
    val statusText: String,
    val etaStart: String?,
    val etaEnd: String?,
    val events: List<TrackingEvent>,
)

/** A parcel on its way to the logged-in user, as listed by the carrier's account page. */
data class AccountParcel(val trackingCode: String, val postcode: String?, val label: String?)

interface Carrier {
    val id: String
    val displayName: String
    val needsPostcode: Boolean

    /** Used for the stripe on carrier and parcel cards and the carrier name. */
    val brandColor: Color

    /** Page the user logs in on (in an in-app WebView); null = no account support. */
    val accountUrl: String? get() = null

    /** Throws on failure; the message is shown to the user. */
    suspend fun track(trackingCode: String, postcode: String?): TrackUpdate

    /** Undelivered parcels addressed to the logged-in user. Throws on failure, like [track]. */
    suspend fun fetchAccountParcels(): List<AccountParcel> = error("$displayName has no account support")
}

class Carriers(webCapture: WebCapture) {
    val all: List<Carrier> = listOf(PostNlCarrier(webCapture), DhlCarrier(webCapture))

    fun byId(id: String): Carrier? = all.firstOrNull { it.id == id }
}
