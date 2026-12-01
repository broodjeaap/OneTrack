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
    fun updateWithoutLinksKeepsEverything() {
        assertEquals(listOf(postNl, amazon.copy(label = "x")), listOf(postNl, amazon).updateAndMerge("a") { it.copy(label = "x") })
    }

    @Test
    fun deletedParcelIsNoOp() {
        assertEquals(listOf(postNl), listOf(postNl).updateAndMerge("gone") { it.copy(otherIds = listOf(TrackingId("postnl", "3SABC"))) })
    }
}
