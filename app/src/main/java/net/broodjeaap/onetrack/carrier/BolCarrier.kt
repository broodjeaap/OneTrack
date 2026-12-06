package net.broodjeaap.onetrack.carrier

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingId
import net.broodjeaap.onetrack.web.WebCapture

/** What [BolCarrier.DETAILS_SCRIPT] returns from an order item's details page. */
@Serializable
internal data class BolItem(
    val status: String? = null, // "Wordt morgen bezorgd", "Bezorgd"
    val carrier: String? = null, // "PostNL", "DHL Parcel", "Briefpost", "Anders"
    val trackText: String? = null, // "Bekijk track & trace (3SBUSK733852848)"
    val trackHref: String? = null, // the carrier's tracking page, with the postcode in it
)

/** What [BolCarrier.ORDERS_SCRIPT] returns per order item card. */
@Serializable
internal data class BolCard(val href: String? = null, val title: String? = null, val status: String? = null)

private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
private val nlPostcode = Regex("""\b(\d{4}) ?([A-Z]{2})\b""")

internal fun parseBol(body: String): ShopTracking {
    val item = try {
        json.decodeFromString<BolItem?>(body)
    } catch (e: IllegalArgumentException) { // includes SerializationException
        error("bol: unexpected response")
    } ?: error("bol: order not found")
    val statusText = item.status ?: error("bol: unexpected response")
    val code = item.trackText?.let { Regex("""\(([A-Za-z0-9]+)\)""").find(it) }?.groupValues?.get(1)?.uppercase()
    val status = when {
        statusText.startsWith("Bezorgd") -> ParcelStatus.DELIVERED
        statusText.startsWith("Geannuleerd") -> ParcelStatus.CANCELLED
        statusText.startsWith("Retour") -> ParcelStatus.RETURNED
        code != null -> ParcelStatus.IN_TRANSIT
        else -> ParcelStatus.PRE_TRANSIT
    }
    return ShopTracking(
        update = TrackUpdate(status = status, statusText = statusText, etaStart = null, etaEnd = null, events = emptyList()),
        link = if (code != null && item.carrier != null) TrackingId(item.carrier, code) else null,
        postcode = item.trackHref?.let { nlPostcode.find(it) }?.let { it.groupValues[1] + it.groupValues[2] },
    )
}

/** Order items not yet delivered or cancelled; tracking code "<orderNumber>/<orderItemId>". */
internal fun parseBolOrders(body: String): List<AccountParcel> {
    val cards = try {
        json.decodeFromString<List<BolCard>?>(body)
    } catch (e: IllegalArgumentException) { // includes SerializationException
        null
    } ?: error("bol: unexpected account response")
    return cards.filter { c -> listOf("Bezorgd", "Geannuleerd", "Retour").none { c.status?.startsWith(it) == true } }.mapNotNull { c ->
        val m = Regex("""/details/(\w+)/\?order_item_id=(\d+)""").find(c.href ?: return@mapNotNull null) ?: return@mapNotNull null
        // Titles run on with keywords after " | " or " – ".
        val label = c.title?.substringBefore(" | ")?.substringBefore(" – ")?.trim()?.take(60)
        AccountParcel("${m.groupValues[1]}/${m.groupValues[2]}".uppercase(), postcode = null, label = label)
    }
}

/**
 * bol.com order items, via the logged-in order pages. Items are delivered by PostNL, DHL or a partner's own
 * carrier; when that is one of [handoff], its own tracking is used instead.
 */
class BolCarrier(private val webCapture: WebCapture, private val handoff: List<Carrier>) : Carrier {
    override val id = "bol"
    override val displayName = "bol"
    override val needsPostcode = false
    override val brandColor = Color(0xFF0000A4) // bol blue

    override val accountUrl = "$ORIGIN/nl/nl/account/bestellingen/overzicht/"
    override val logoutUrl = "https://login.bol.com/logout" // end_session_endpoint of login.bol.com

    override suspend fun track(trackingCode: String, postcode: String?): TrackUpdate {
        val order = trackingCode.substringBefore('/')
        val item = trackingCode.substringAfter('/', "")
        require(item.isNotEmpty()) { "bol orders are imported from your account: log in under Carriers" }
        val body = webCapture.extract("$ORIGIN/nl/nl/account/bestellingen/details/$order/?order_item_id=$item", DETAILS_SCRIPT, LOGGED_OUT)
        val bol = try {
            parseBol(body)
        } catch (e: IllegalStateException) {
            Log.w("OneTrack", "bol body: ${body.take(2000)}")
            throw e
        }
        return bol.handOff(handoff)
    }

    override suspend fun fetchAccountParcels(): List<AccountParcel> {
        val body = webCapture.extract(accountUrl, ORDERS_SCRIPT, LOGGED_OUT, timeoutMillis = 45_000)
        return try {
            parseBolOrders(body)
        } catch (e: IllegalStateException) {
            Log.w("OneTrack", "bol account body: ${body.take(2000)}")
            throw e
        }
    }

    internal companion object {
        const val ORIGIN = "https://www.bol.com"
        val LOGGED_OUT = Regex("""^https://login\.bol\.com/""")

        // The status line's text pieces, in order: status, address, "Bezorging door <carrier>", track & trace link.
        const val DETAILS_SCRIPT = """
(function (d) {
  var line = d.querySelector('[data-testid="status-line"]');
  if (!line) return null;
  var texts = Array.prototype.filter.call(line.querySelectorAll('span'), function (e) { return !e.children.length && e.textContent.trim(); })
    .map(function (e) { return e.textContent.replace(/\s+/g, ' ').trim(); });
  var carrier = texts.map(function (t) { var m = /^Bezorg(?:ing|d) door (.+)/.exec(t); return m && m[1]; }).filter(Boolean)[0] || null;
  var a = Array.prototype.filter.call(line.querySelectorAll('a[href]'), function (e) { return /track/i.test(e.textContent); })[0];
  return { status: texts[0] || null, carrier: carrier, trackText: a ? a.textContent.trim() : null, trackHref: a ? a.href : null };
})(document)
"""

        const val ORDERS_SCRIPT = """
(function (d) {
  if (location.pathname.indexOf('/account/bestellingen/overzicht') < 0) return null;
  return Array.prototype.map.call(d.querySelectorAll('a[href*="/bestellingen/details/"]'), function (a) {
    var text = function (id) { var e = a.querySelector('[data-testid="' + id + '"]'); return e ? e.textContent.replace(/\s+/g, ' ').trim() : null; };
    return { href: a.getAttribute('href'), title: text('order-overview-card-product-title') || a.getAttribute('aria-label'), status: text('order-overview-card-status') };
  });
})(document)
"""
    }
}
