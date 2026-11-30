package net.broodjeaap.onetrack.carrier

import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PostNlParserTest {
    @Test
    fun inTransit() {
        val body = """{"colli":{"3SABC123":{"barcode":"3SABC123","isDelivered":false,"statusPhase":{"index":2,"message":"Zending is gesorteerd"},"eta":{"type":"Window","start":"2026-12-01T14:00:00+01:00","end":"2026-12-01T16:00:00+01:00"},"observations":[{"observationDate":"2026-11-30T21:10:00+01:00","description":"Zending is gesorteerd","observationCode":"J01"},{"observationDate":"2026-11-30T18:00:00+01:00","description":"Zending is aangemeld"}],"unknownField":1}},"processed":"x"}"""
        val u = parsePostNl(body, "3SABC123")
        assertEquals(ParcelStatus.IN_TRANSIT, u.status)
        assertEquals("Zending is gesorteerd", u.statusText)
        assertEquals("2026-12-01T14:00:00+01:00", u.etaStart)
        assertEquals("2026-12-01T16:00:00+01:00", u.etaEnd)
        assertEquals(
            listOf(
                TrackingEvent("2026-11-30T21:10:00+01:00", "Zending is gesorteerd"),
                TrackingEvent("2026-11-30T18:00:00+01:00", "Zending is aangemeld"),
            ),
            u.events,
        )
    }

    @Test
    fun deliveredDropsEta() {
        val body = """{"colli":{"3SABC123":{"isDelivered":true,"statusPhase":{"index":4,"message":"Bezorgd"},"eta":{"start":"2026-12-01T14:00:00+01:00","end":"2026-12-01T16:00:00+01:00"}}}}"""
        val u = parsePostNl(body, "3SABC123")
        assertEquals(ParcelStatus.DELIVERED, u.status)
        assertNull(u.etaStart)
        assertNull(u.etaEnd)
    }

    @Test
    fun barcodeKeyIgnoresCase() {
        val body = """{"colli":{"OTHER":{"statusPhase":{"index":0,"message":"wrong"}},"3sabc123":{"statusPhase":{"index":3,"message":"Onderweg"}}}}"""
        val u = parsePostNl(body, "3SABC123")
        assertEquals(ParcelStatus.OUT_FOR_DELIVERY, u.status)
        assertEquals("Onderweg", u.statusText)
    }

    @Test
    fun emptyColliIsNotFound() {
        val e = assertThrows(IllegalStateException::class.java) { parsePostNl("""{"colli":{}}""", "3SABC123") }
        assertEquals("PostNL: shipment not found", e.message)
    }

    @Test
    fun htmlIsUnexpected() {
        val e = assertThrows(IllegalStateException::class.java) { parsePostNl("<html>", "3SABC123") }
        assertEquals("PostNL: unexpected response", e.message)
    }

    @Test
    fun accountKeepsUndeliveredWithPostcodeFromKey() {
        val body = """{"data":{"trackedShipments":{"receiverShipments":[
            {"key":"3SABC123-NL-1234ab","barcode":"3sabc123","title":"bol","delivered":false,"deliveryWindowFrom":null},
            {"key":"3SOLD999-NL-1234AB","barcode":"3SOLD999","title":"old","delivered":true},
            {"key":"CX123456789DE-DE-10115","barcode":"CX123456789DE","title":null,"delivered":false},
            {"key":"nobarcode","delivered":false}
        ],"senderShipments":[{"key":"3SSENT1-NL-1234AB","barcode":"3SSENT1","delivered":false}]}}}"""
        assertEquals(
            listOf(
                AccountParcel("3SABC123", "1234AB", "bol"),
                AccountParcel("CX123456789DE", null, null),
            ),
            parsePostNlAccount(body),
        )
    }

    @Test
    fun accountErrorResponseIsUnexpected() {
        val e = assertThrows(IllegalStateException::class.java) {
            parsePostNlAccount("""{"errors":[{"message":"Unauthorized"}],"data":null}""")
        }
        assertEquals("PostNL: unexpected account response", e.message)
    }
}
