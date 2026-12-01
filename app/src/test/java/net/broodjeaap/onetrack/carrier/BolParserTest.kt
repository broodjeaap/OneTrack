package net.broodjeaap.onetrack.carrier

import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class BolParserTest {
    // Shapes of real DETAILS_SCRIPT output.
    @Test
    fun shippedWithPostNl() {
        val b = parseBol(
            """{"status":"Wordt morgen bezorgd","carrier":"PostNL","trackText":"Bekijk track & trace (3SBUSK733852848)",
                "trackHref":"https://postnl.nl/tracktrace/?B=3SBUSK733852848&P=2905NJ&D=NL&T=C&L=NL"}""",
        )
        assertEquals(ParcelStatus.IN_TRANSIT, b.update.status)
        assertEquals("Wordt morgen bezorgd", b.update.statusText)
        assertEquals(TrackingId("PostNL", "3SBUSK733852848"), b.link)
        assertEquals("2905NJ", b.postcode)
    }

    @Test
    fun deliveredWithDhl() {
        val b = parseBol(
            """{"status":"Bezorgd","carrier":"DHL Parcel","trackText":"Bekijk track & trace (JVGL06419758001870362006)",
                "trackHref":"https://my.dhlecommerce.nl/home/tracktrace/JVGL06419758001870362006/2905NJ?lang=nl-nl"}""",
        )
        assertEquals(ParcelStatus.DELIVERED, b.update.status)
        assertEquals(TrackingId("DHL Parcel", "JVGL06419758001870362006"), b.link)
        assertEquals("2905NJ", b.postcode)
    }

    @Test
    fun letterPostHasNoLink() {
        val b = parseBol("""{"status":"Wordt op z'n laatst morgen bezorgd","carrier":"Briefpost","trackText":null,"trackHref":null}""")
        assertEquals(ParcelStatus.PRE_TRANSIT, b.update.status)
        assertNull(b.link)
    }

    @Test
    fun unrecognizedPageIsNotFound() {
        val e = assertThrows(IllegalStateException::class.java) { parseBol("null") }
        assertEquals("bol: order not found", e.message)
    }

    @Test
    fun accountKeepsUndeliveredItems() {
        // Shape of real ORDERS_SCRIPT output.
        val body = """[
            {"href":"/nl/nl/account/bestellingen/details/C000LPF60H/?order_item_id=45361423111000","title":"Astra 4 - Verdwaald in de ruimte","status":"Wordt morgen bezorgd"},
            {"href":"/nl/nl/account/bestellingen/details/C000LPF60H/?order_item_id=45361423111001","title":"Yotsuba&","status":"Bezorgd"},
            {"href":"/nl/nl/account/bestellingen/details/C000LPF60H/?order_item_id=45361423111002","title":"Katten Stickers 50 Stuks | Grappige Dieren Stickers","status":"Wordt op z'n laatst morgen bezorgd"},
            {"href":"/nl/nl/account/bestellingen/details/C000J1J8KK/?order_item_id=45118444081000","title":"Betaïne HCL","status":"Geannuleerd"}
        ]"""
        assertEquals(
            listOf(
                AccountParcel("C000LPF60H/45361423111000", null, "Astra 4 - Verdwaald in de ruimte"),
                AccountParcel("C000LPF60H/45361423111002", null, "Katten Stickers 50 Stuks"),
            ),
            parseBolOrders(body),
        )
    }
}
