package net.broodjeaap.onetrack.carrier

import android.util.Log
import android.webkit.CookieManager
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingEvent
import net.broodjeaap.onetrack.data.TrackingId
import net.broodjeaap.onetrack.web.WebCapture

data class TrackUpdate(
    val status: ParcelStatus,
    val statusText: String,
    val etaStart: String?,
    val etaEnd: String?,
    val events: List<TrackingEvent>,
    /** Codes of other carriers for the same parcel (e.g. the PostNL code of an Amazon order); kept on the parcel. */
    val otherIds: List<TrackingId> = emptyList(),
)

/** A parcel on its way to the logged-in user, as listed by the carrier's account page. */
data class AccountParcel(val trackingCode: String, val postcode: String?, val label: String?)

/**
 * A shop's (Amazon, bol) own view of a parcel, plus [link]: the code of the carrier delivering it, named as the
 * shop names it ("PostNL", "DHL Parcel", "FedEx"). [postcode] is the delivery postcode, when the page shows it.
 */
internal class ShopTracking(val update: TrackUpdate, val link: TrackingId?, val postcode: String?) {
    /**
     * Tracks with the delivering carrier when it is one of [carriers], else (or when that fails) keeps the shop's
     * view. Either way the carrier's code is recorded on the parcel, so a separate import of it is the same parcel.
     */
    suspend fun handOff(carriers: List<Carrier>): TrackUpdate {
        val link = link ?: return update
        val target = carriers.firstOrNull { link.carrierId.startsWith(it.displayName, ignoreCase = true) }
        val linked = update.copy(otherIds = listOf(TrackingId(target?.id ?: link.carrierId, link.code)))
        if (target == null || (target.needsPostcode && postcode == null)) return linked
        return try {
            target.track(link.code, postcode).copy(otherIds = linked.otherIds)
        } catch (e: TimeoutCancellationException) { // before CancellationException: it is one
            linked
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("OneTrack", "Hand-off to ${target.displayName} failed", e)
            linked
        }
    }
}

interface Carrier {
    val id: String
    val displayName: String
    val needsPostcode: Boolean

    /** Used for the stripe on carrier and parcel cards and the carrier name. */
    val brandColor: Color

    /** Page the user logs in on (in an in-app WebView); null = no account support. */
    val accountUrl: String? get() = null

    /** The carrier's own sign-out endpoint, ending the session the login page started; set with [accountUrl]. */
    val logoutUrl: String? get() = null

    /** Throws on failure; the message is shown to the user. */
    suspend fun track(trackingCode: String, postcode: String?): TrackUpdate

    /** Undelivered parcels addressed to the logged-in user. Throws on failure, like [track]. */
    suspend fun fetchAccountParcels(): List<AccountParcel> = error("$displayName has no account support")
}

class Carriers(private val webCapture: WebCapture) {
    private val postNl = PostNlCarrier(webCapture)
    private val dhl = DhlCarrier(webCapture)
    val all: List<Carrier> = listOf(
        postNl,
        dhl,
        AmazonCarrier(webCapture, handoff = listOf(postNl, dhl)),
        BolCarrier(webCapture, handoff = listOf(postNl, dhl)),
    )

    fun byId(id: String): Carrier? = all.firstOrNull { it.id == id }

    /** Logs out of [carrier] only: the other carriers' sessions share the WebView profile and stay. */
    suspend fun logout(carrier: Carrier) {
        webCapture.visit(requireNotNull(carrier.logoutUrl))
        CookieManager.getInstance().flush()
    }
}
