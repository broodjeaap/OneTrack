package net.broodjeaap.onetrack.data

import kotlinx.serialization.Serializable

@Serializable
enum class ParcelStatus { UNKNOWN, PRE_TRANSIT, IN_TRANSIT, OUT_FOR_DELIVERY, DELIVERED }

/** [timestamp] is the raw ISO-8601 string as returned by the carrier. */
@Serializable
data class TrackingEvent(val timestamp: String, val description: String)

@Serializable
data class Parcel(
    val id: String,
    val carrierId: String,
    val trackingCode: String,
    val postcode: String? = null,
    val label: String? = null,
    val status: ParcelStatus = ParcelStatus.UNKNOWN,
    val statusText: String? = null,
    val etaStart: String? = null, // raw ISO
    val etaEnd: String? = null, // raw ISO
    val events: List<TrackingEvent> = emptyList(),
    val via: String? = null, // see TrackUpdate.via
    val lastChecked: Long? = null, // epoch millis of last attempt; null = never checked
    val lastError: String? = null,
    /** Archived parcels are listed last, dimmed, and no longer refreshed. */
    val archived: Boolean = false,
)
