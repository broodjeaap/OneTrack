package net.broodjeaap.onetrack.carrier

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingEvent
import net.broodjeaap.onetrack.data.TrackingId
import net.broodjeaap.onetrack.web.WebCapture
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoField
import java.util.Locale

/** What [TRACK_SCRIPT] returns from the progress-tracker page. */
@Serializable
internal data class AmazonTracker(
    val state: AmazonState? = null,
    val carrier: String? = null, // "Delivery by Amazon", "Delivery By FedEx"
    val address: String? = null,
    val events: List<AmazonEvent> = emptyList(),
)

/** The page's own `page-state` JSON. */
@Serializable
internal data class AmazonState(
    val trackingId: String? = null,
    val promise: AmazonPromise? = null,
    val progressTracker: AmazonProgress? = null,
)

@Serializable
internal data class AmazonPromise(val promiseMessage: String? = null)

@Serializable
internal data class AmazonProgress(val lastReachedMilestone: String? = null)

/** [date] like "Monday, 30 November", [time] like "7:27 pm" or empty. */
@Serializable
internal data class AmazonEvent(val date: String? = null, val time: String? = null, val message: String? = null, val location: String? = null)

/** What [ORDERS_SCRIPT] returns per order tile that links to a progress tracker. */
@Serializable
internal data class AmazonOrderTile(val href: String? = null, val title: String? = null, val status: String? = null)

/** The tracker page as Amazon shows it, plus [link]: the delivering carrier's code, unless Amazon delivers itself. */
internal class AmazonTracking(val update: TrackUpdate, val link: TrackingId?, val postcode: String?)

private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

private val dayMonth = DateTimeFormatterBuilder().appendPattern("d MMMM").parseDefaulting(ChronoField.YEAR, 2000).toFormatter(Locale.ENGLISH)
private val clock = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
private val nlPostcode = Regex("""\b(\d{4}) ?([A-Z]{2})\b""")

/** The page omits the year: take the latest one that does not put the date in the future. Raw text when unparseable. */
internal fun amazonTimestamp(date: String, time: String?, today: LocalDate): String = try {
    val parsed = LocalDate.parse(date.substringAfter(", "), dayMonth)
    var day = parsed.withYear(today.year)
    if (day.isAfter(today.plusDays(1))) day = day.minusYears(1)
    if (time.isNullOrBlank()) day.toString() else day.atTime(LocalTime.parse(time.uppercase(), clock)).toString()
} catch (e: DateTimeParseException) {
    listOfNotNull(date, time).joinToString(" ")
}

internal fun parseAmazon(body: String, today: LocalDate): AmazonTracking {
    val page = try {
        json.decodeFromString<AmazonTracker?>(body)
    } catch (e: IllegalArgumentException) { // includes SerializationException
        error("Amazon: unexpected response")
    }
    val state = page?.state ?: error("Amazon: order not found")
    val events = page.events.mapNotNull { e ->
        val message = e.message ?: return@mapNotNull null
        TrackingEvent(
            amazonTimestamp(e.date.orEmpty(), e.time, today),
            if (e.location.isNullOrBlank()) message else "$message · ${e.location}",
        )
    }
    // shortcut: only ORDERED and DELIVERED seen so far; other milestones count as in transit.
    val status = when (state.progressTracker?.lastReachedMilestone) {
        null -> ParcelStatus.UNKNOWN
        "ORDERED" -> ParcelStatus.PRE_TRANSIT
        "OUT_FOR_DELIVERY" -> ParcelStatus.OUT_FOR_DELIVERY
        "DELIVERED" -> ParcelStatus.DELIVERED
        else -> ParcelStatus.IN_TRANSIT
    }
    val deliveredBy = page.carrier?.replace(Regex("^Delivery by ", RegexOption.IGNORE_CASE), "")
    val trackingId = state.trackingId?.ifBlank { null }?.uppercase()
    return AmazonTracking(
        update = TrackUpdate(
            status = status,
            statusText = state.promise?.promiseMessage ?: events.firstOrNull()?.description ?: "Unknown",
            etaStart = null, // only a relative "Arriving Friday", shown as the status text
            etaEnd = null,
            events = events,
        ),
        // Carrier name for now; track() swaps in the app's carrier id when it supports that carrier.
        link = if (deliveredBy == null || trackingId == null || deliveredBy.equals("Amazon", ignoreCase = true)) null else TrackingId(deliveredBy, trackingId),
        postcode = page.address?.let { nlPostcode.find(it) }?.let { it.groupValues[1] + it.groupValues[2] },
    )
}

/** Order tiles not yet delivered; tracking code "<orderId>/<itemId>" identifies the tracker page. */
internal fun parseAmazonOrders(body: String): List<AccountParcel> {
    val tiles = try {
        json.decodeFromString<List<AmazonOrderTile>?>(body)
    } catch (e: IllegalArgumentException) { // includes SerializationException
        null
    } ?: error("Amazon: unexpected account response")
    return tiles.filter { it.status?.startsWith("Delivered", ignoreCase = true) != true }.mapNotNull { t ->
        val href = t.href ?: return@mapNotNull null
        val orderId = Regex("""[?&]orderId=([\w-]+)""").find(href)?.groupValues?.get(1) ?: return@mapNotNull null
        val itemId = Regex("""[?&]itemId=(\w+)""").find(href)?.groupValues?.get(1) ?: return@mapNotNull null
        // Product titles run on with specs after the first comma.
        AccountParcel("$orderId/$itemId".uppercase(), postcode = null, label = t.title?.substringBefore(',')?.trim()?.take(60))
    }
}

/**
 * amazon.nl orders, via the logged-in order pages (Amazon has no public tracking page). When the tracker
 * names one of [handoff] as the delivering carrier, that carrier's own tracking is used instead.
 */
class AmazonCarrier(private val webCapture: WebCapture, private val handoff: List<Carrier>) : Carrier {
    override val id = "amazon"
    override val displayName = "Amazon"
    override val needsPostcode = false
    override val brandColor = Color(0xFF232F3E) // "squid ink"; Amazon orange would clash with PostNL

    override val accountUrl = "https://www.amazon.nl/gp/css/order-history"

    override suspend fun track(trackingCode: String, postcode: String?): TrackUpdate {
        val orderId = trackingCode.substringBefore('/')
        val itemId = trackingCode.substringAfter('/', "")
        require(itemId.isNotEmpty()) { "Amazon orders are imported from your account: log in under Carriers" }
        val body = webCapture.extract("$ORIGIN/-/en/progress-tracker/package?orderId=$orderId&itemId=$itemId", TRACK_SCRIPT, LOGGED_OUT)
        val amazon = try {
            parseAmazon(body, LocalDate.now())
        } catch (e: IllegalStateException) {
            Log.w("OneTrack", "Amazon body: ${body.take(2000)}")
            throw e
        }
        val link = amazon.link ?: return amazon.update
        val target = handoff.firstOrNull { link.carrierId.startsWith(it.displayName, ignoreCase = true) }
        val linked = amazon.update.copy(otherIds = listOf(TrackingId(target?.id ?: link.carrierId, link.code)))
        if (target == null || (target.needsPostcode && amazon.postcode == null)) return linked
        return try {
            target.track(link.code, amazon.postcode).copy(otherIds = linked.otherIds)
        } catch (e: TimeoutCancellationException) { // before CancellationException: it is one
            linked
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("OneTrack", "Amazon hand-off to ${target.displayName} failed", e)
            linked
        }
    }

    override suspend fun fetchAccountParcels(): List<AccountParcel> {
        val body = webCapture.extract("$ORIGIN/-/en/your-orders/orders", ORDERS_SCRIPT, LOGGED_OUT, timeoutMillis = 45_000)
        return try {
            parseAmazonOrders(body)
        } catch (e: IllegalStateException) {
            Log.w("OneTrack", "Amazon account body: ${body.take(2000)}")
            throw e
        }
    }

    private companion object {
        const val ORIGIN = "https://www.amazon.nl"
        val LOGGED_OUT = Regex("""^https://www\.amazon\.nl/(-/\w+/)?ap/signin""")

        const val TRACK_SCRIPT = """
(function (d) {
  var stateEl = d.querySelector('script[data-a-state*="page-state"]');
  if (!stateEl) return null;
  var text = function (sel) { var e = d.querySelector(sel); return e ? e.textContent.replace(/\s+/g, ' ').trim() : null; };
  var events = [], date = null, time = null;
  d.querySelectorAll('#tracking-events-container :is(.tracking-event-date, .tracking-event-time, .tracking-event-message, .tracking-event-location)').forEach(function (e) {
    var t = e.textContent.replace(/\s+/g, ' ').trim();
    if (e.classList.contains('tracking-event-date')) { date = t; time = null; }
    else if (e.classList.contains('tracking-event-time')) time = t;
    else if (e.classList.contains('tracking-event-message')) { events.push({ date: date, time: time, message: t }); time = null; }
    else if (events.length) events[events.length - 1].location = t;
  });
  return { state: JSON.parse(stateEl.textContent), carrier: text('.pt-delivery-card-wrapper h3'), address: text('.shippingAddress'), events: events };
})(document)
"""

        const val ORDERS_SCRIPT = """
(function (d) {
  if (!d.querySelector('.your-orders-mobile-content-container, .your-orders-content-container')) return null;
  return Array.prototype.map.call(d.querySelectorAll('a[href*="/progress-tracker/package"]'), function (a) {
    var tile = a.closest('.past-purchase-tile') || a.parentElement;
    var img = tile.querySelector('img[alt]');
    var status = tile.querySelector('[class*="primary-text"]');
    return { href: a.href, title: img ? img.alt : null, status: status ? status.textContent.replace(/\s+/g, ' ').trim() : null };
  });
})(document)
"""
    }
}
