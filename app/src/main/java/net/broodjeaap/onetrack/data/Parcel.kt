package net.broodjeaap.onetrack.data

import kotlinx.serialization.Serializable

@Serializable
enum class ParcelStatus {
    UNKNOWN, PRE_TRANSIT, IN_TRANSIT, OUT_FOR_DELIVERY,
    /** Waiting at a pickup point or locker. */
    AWAITING_PICKUP,
    /** Delivery attempted or held up; the carrier retries or sends it back. */
    DELIVERY_FAILED,
    DELIVERED, RETURNED, CANCELLED;

    /** Nothing happens to the parcel anymore. */
    val final: Boolean get() = this == DELIVERED || this == RETURNED || this == CANCELLED
}

/** [timestamp] is the raw ISO-8601 string as returned by the carrier. */
@Serializable
data class TrackingEvent(val timestamp: String, val description: String)

/**
 * The same parcel as known by another carrier, e.g. the PostNL code of an Amazon order.
 * [carrierId] is an app carrier id when the app supports that carrier, else the carrier's name (e.g. "FedEx").
 */
@Serializable
data class TrackingId(val carrierId: String, val code: String)

@Serializable
data class Parcel(
    val id: String,
    val carrierId: String,
    val trackingCode: String,
    val postcode: String? = null,
    val label: String? = null,
    /** Names of the other shop items packed in the same box (see [updateAndMerge]); [label] is the first. */
    val moreItems: List<String> = emptyList(),
    val status: ParcelStatus = ParcelStatus.UNKNOWN,
    val statusText: String? = null,
    val etaStart: String? = null, // raw ISO
    val etaEnd: String? = null, // raw ISO
    val events: List<TrackingEvent> = emptyList(),
    /** Other codes this parcel goes by; a parcel with one of them is the same parcel (see [ParcelRepository.add]). */
    val otherIds: List<TrackingId> = emptyList(),
    val lastChecked: Long? = null, // epoch millis of last attempt; null = never checked
    val lastError: String? = null,
    /** Archived parcels are listed last, dimmed, and no longer refreshed. */
    val archived: Boolean = false,
) {
    fun matches(carrierId: String, code: String): Boolean =
        (this.carrierId == carrierId && trackingCode == code) || TrackingId(carrierId, code) in otherIds

    /** Still on its way: refreshed, and wakes the Eye (see [net.broodjeaap.onetrack.updateLauncherIcon]). */
    val expected: Boolean get() = !archived && !status.final
}
