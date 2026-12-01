package net.broodjeaap.onetrack.carrier

import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class AmazonParserTest {
    private val today = LocalDate.of(2026, 12, 1)

    // Shape of real (trimmed) TRACK_SCRIPT output.
    private val fedEx = """{"state":{"orderId":"408-0424529-9254747","shortStatus":"DELIVERED",
        "promise":{"promiseMessage":"Delivered 20 November"},"progressTracker":{"lastReachedMilestone":"DELIVERED"},"trackingId":"385035051036"},
        "carrier":"Delivery By FedEx","address":"David Lemelerberg 1 Capelle aan den Ijssel, Zuid-Holland 2905 NJ",
        "events":[{"date":"Friday, 20 November","time":"11:22 am","message":"Delivered","location":"CAPELLE AAN DEN IJSSEL, ZH NL"},
                  {"date":"Wednesday, 18 November","time":"","message":"Package left the courier facility","location":""}]}"""

    @Test
    fun deliveredByOtherCarrier() {
        val a = parseAmazon(fedEx, today)
        assertEquals(ParcelStatus.DELIVERED, a.update.status)
        assertEquals("Delivered 20 November", a.update.statusText)
        assertEquals(
            listOf(
                TrackingEvent("2026-11-20T11:22", "Delivered · CAPELLE AAN DEN IJSSEL, ZH NL"),
                TrackingEvent("2026-11-18", "Package left the courier facility"),
            ),
            a.update.events,
        )
        assertEquals("FedEx · 385035051036", a.update.via)
        assertEquals("FedEx", a.deliveredBy)
        assertEquals("385035051036", a.trackingId)
        assertEquals("2905NJ", a.postcode)
    }

    @Test
    fun orderedNotDispatchedYet() {
        val a = parseAmazon(
            """{"state":{"promise":{"promiseMessage":"Arriving Friday"},"progressTracker":{"lastReachedMilestone":"ORDERED"},"trackingId":""},
               "carrier":null,"address":null,"events":[]}""",
            today,
        )
        assertEquals(ParcelStatus.PRE_TRANSIT, a.update.status)
        assertEquals("Arriving Friday", a.update.statusText)
        assertNull(a.trackingId)
        assertNull(a.update.via)
    }

    @Test
    fun amazonOwnDeliveryHasNoVia() {
        assertNull(parseAmazon(fedEx.replace("Delivery By FedEx", "Delivery by Amazon"), today).update.via)
    }

    @Test
    fun eventsFromLastYearAroundNewYear() {
        assertEquals("2026-12-30T19:27", amazonTimestamp("Wednesday, 30 December", "7:27 pm", LocalDate.of(2027, 1, 2)))
        assertEquals("2027-01-02T00:05", amazonTimestamp("Saturday, 2 January", "12:05 am", LocalDate.of(2027, 1, 2)))
    }

    @Test
    fun unrecognizedPageIsNotFound() {
        val e = assertThrows(IllegalStateException::class.java) { parseAmazon("null", today) }
        assertEquals("Amazon: order not found", e.message)
    }

    @Test
    fun accountKeepsUndeliveredTiles() {
        // Shape of real (trimmed) ORDERS_SCRIPT output.
        val body = """[
            {"href":"https://www.amazon.nl/-/en/progress-tracker/package?itemId=phrgkuiprnsvoo&ref=x&orderId=408-9094211-9273165&_encoding=UTF8",
             "title":"Switch 2 Dock, 4K@60Hz HDR, 100W PD","status":"Arriving Friday"},
            {"href":"https://www.amazon.nl/-/en/progress-tracker/package?itemId=abc&orderId=171-1-2","title":"Heater","status":"Delivered 30 November"}
        ]"""
        assertEquals(listOf(AccountParcel("408-9094211-9273165/PHRGKUIPRNSVOO", null, "Switch 2 Dock")), parseAmazonOrders(body))
    }
}
