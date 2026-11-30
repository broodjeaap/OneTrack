package net.broodjeaap.onetrack.carrier

import net.broodjeaap.onetrack.data.ParcelStatus
import net.broodjeaap.onetrack.data.TrackingEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DhlParserTest {
    private val translations = """{"events":{"category":{"DELIVERED":"Bezorgd"},"status":{
        "DELIVERED":"Bezorgd","OUT_FOR_DELIVERY":"Onderweg met de bezorger",
        "PARCEL_SORTED_AT_HUB":"Verwerkt in het sorteercentrum","PRENOTIFICATION_RECEIVED":"Zending nog niet ontvangen of verwerkt"}}}"""

    // Shape of a real (trimmed) receiver-parcel-api/track-trace response.
    private fun body(phases: String, deliveredAt: String = "null", moment: String = "{}") = """[{"id":"x","barcode":"JVGL123",
        "view":{"barcode":"JVGL123","phases":[$phases],"deliveryMomentView":$moment,"infoMessages":[]},
        "deliveredAt":$deliveredAt,"returnedAt":null}]"""

    @Test
    fun deliveredWithEventsNewestFirst() {
        val u = parseDhl(
            body(
                """{"phase":"DELIVERED","events":[{"timestamp":"2026-11-30T13:03:55Z","key":"DELIVERED","exception":false}]},
                   {"phase":"UNDERWAY","events":[{"timestamp":"2026-11-30T00:36:58Z","key":"PARCEL_SORTED_AT_HUB"},{"timestamp":"2026-11-29T20:00:00Z","key":"SOME_NEW_KEY"}]}""",
                deliveredAt = "\"2026-11-30T14:03:55+01:00\"",
                moment = """{"stateMessage":"DELIVERED_AT","momentIndication":"2026-11-30T14:03:55+01:00"}""",
            ),
            translations,
            "jvgl123",
        )
        assertEquals(ParcelStatus.DELIVERED, u.status)
        assertEquals("Bezorgd", u.statusText)
        assertNull(u.etaStart)
        assertEquals(
            listOf(
                TrackingEvent("2026-11-30T13:03:55Z", "Bezorgd"),
                TrackingEvent("2026-11-30T00:36:58Z", "Verwerkt in het sorteercentrum"),
                TrackingEvent("2026-11-29T20:00:00Z", "Some new key"),
            ),
            u.events,
        )
    }

    @Test
    fun inDeliveryUsesInterval() {
        val u = parseDhl(
            body(
                """{"phase":"DELIVERED","events":[]},{"phase":"IN_DELIVERY","events":[{"timestamp":"2026-12-01T09:57:45Z","key":"OUT_FOR_DELIVERY"}]}""",
                moment = """{"intervalIndication":{"indicationType":"IntervalIndication","start":"2026-12-01T14:00:00+01:00","end":"2026-12-01T16:00:00+01:00"}}""",
            ),
            translations,
            "JVGL123",
        )
        assertEquals(ParcelStatus.OUT_FOR_DELIVERY, u.status)
        assertEquals("Onderweg met de bezorger", u.statusText)
        assertEquals("2026-12-01T14:00:00+01:00", u.etaStart)
        assertEquals("2026-12-01T16:00:00+01:00", u.etaEnd)
    }

    @Test
    fun missingTranslationsFallBackToKeys() {
        val u = parseDhl(body("""{"phase":"DATA_RECEIVED","events":[{"timestamp":"t","key":"PRENOTIFICATION_RECEIVED"}]}"""), "<html>", "JVGL123")
        assertEquals(ParcelStatus.PRE_TRANSIT, u.status)
        assertEquals("Prenotification received", u.statusText)
    }

    @Test
    fun notFound() {
        val e = assertThrows(IllegalStateException::class.java) {
            parseDhl("""{"key":"ParcelNotFoundInDatabase","message":"Could not find parcel"}""", translations, "JVGL123")
        }
        assertEquals("DHL: shipment not found", e.message)
    }

    @Test
    fun accountKeepsUndeliveredWithReceiverPostcodeAndSender() {
        // Shape of a real (trimmed) receiver-parcel-api/parcels?tab=incoming response.
        val body = """{"parcels":[
            {"parcelId":"a","status":"DELIVERED","category":"DELIVERED","barcode":"JVGL0637312005604633",
             "receiver":{"name":"X","address":{"countryCode":"NL","postalCode":"2905NJ"}},"sender":{"name":"bol"}},
            {"parcelId":"b","status":"IN_DELIVERY","category":"IN_DELIVERY","barcode":"jvgl0999",
             "receiver":{"name":"X","address":{"countryCode":"NL","postalCode":"2905 nj"}},"sender":{"name":"bol"},
             "receivingTimeIndication":{"moment":"2026-12-01T12:00:00Z","indicationType":"MomentIndication"}},
            {"parcelId":"c","status":"UNDERWAY","category":"UNDERWAY","barcode":"3SMPK1","receiver":null,"sender":null}
        ],"postalCodeValidations":[]}"""
        assertEquals(
            listOf(AccountParcel("JVGL0999", "2905NJ", "bol"), AccountParcel("3SMPK1", null, null)),
            parseDhlAccount(body),
        )
    }

}
