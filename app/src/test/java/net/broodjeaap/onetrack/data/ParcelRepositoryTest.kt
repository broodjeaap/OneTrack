package net.broodjeaap.onetrack.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelRepositoryTest {
    private val postNl = Parcel(id = "p", carrierId = "postnl", trackingCode = "3SABC", label = "Amazon")
    private val amazon = Parcel(id = "a", carrierId = "amazon", trackingCode = "408-1/X")
    private val other = Parcel(id = "o", carrierId = "dhl", trackingCode = "3SABC") // same code, other carrier

    @Test
    fun linkingAmazonOrderDropsItsPostNlImport() {
        val merged = listOf(postNl, amazon, other).updateAndMerge("a") { it.copy(otherIds = listOf(TrackingId("postnl", "3SABC"))) }
        assertEquals(listOf("a", "o"), merged.map { it.id })
        assertTrue(merged.first().matches("postnl", "3SABC")) // a later PostNL import is recognized
    }

    @Test
    fun bolItemsInOneBoxBecomeOneParcel() {
        val box = listOf(TrackingId("postnl", "3SABC"))
        val astra = Parcel(id = "1", carrierId = "bol", trackingCode = "C0/1", label = "Astra 4", otherIds = box)
        val bobbi = Parcel(id = "2", carrierId = "bol", trackingCode = "C0/2", label = "Bobbi")
        val merged = listOf(postNl, astra, bobbi).updateAndMerge("2") { it.copy(otherIds = box) }
        assertEquals(1, merged.size)
        assertEquals("Bobbi", merged[0].label)
        assertEquals(listOf("Astra 4"), merged[0].moreItems) // PostNL's sender label is not added
        assertTrue(merged[0].matches("bol", "C0/1")) // re-importing the folded item finds this parcel
        assertTrue(merged[0].matches("postnl", "3SABC"))
    }

    @Test
    fun updateWithoutLinksKeepsEverything() {
        assertEquals(listOf(postNl, amazon.copy(label = "x")), listOf(postNl, amazon).updateAndMerge("a") { it.copy(label = "x") })
    }

    @Test
    fun deletedParcelIsNoOp() {
        assertEquals(listOf(postNl), listOf(postNl).updateAndMerge("gone") { it.copy(otherIds = listOf(TrackingId("postnl", "3SABC"))) })
    }
}
