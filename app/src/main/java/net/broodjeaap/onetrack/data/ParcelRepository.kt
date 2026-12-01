package net.broodjeaap.onetrack.data

import android.content.Context
import androidx.datastore.dataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

private val Context.parcelStore by dataStore(
    fileName = "parcels.json",
    serializer = JsonSerializer(ListSerializer(Parcel.serializer()), emptyList()),
)

class ParcelRepository(context: Context) {
    private val store = context.parcelStore

    val parcels: Flow<List<Parcel>> = store.data

    /** Returns false when the parcel was already tracked, under this or another carrier's code. */
    suspend fun add(carrierId: String, trackingCode: String, postcode: String?, label: String?): Boolean {
        val code = trackingCode.trim().uppercase()
        var added = false
        store.updateData { parcels ->
            added = parcels.none { it.matches(carrierId, code) }
            if (!added) {
                parcels
            } else {
                parcels + Parcel(
                    id = UUID.randomUUID().toString(),
                    carrierId = carrierId,
                    trackingCode = code,
                    postcode = postcode?.replace(" ", "")?.uppercase()?.ifEmpty { null },
                    label = label?.trim()?.ifEmpty { null },
                )
            }
        }
        return added
    }

    suspend fun remove(id: String) {
        store.updateData { parcels -> parcels.filterNot { it.id == id } }
    }

    /** No-op when the parcel was deleted in the meantime. See [updateAndMerge]. */
    suspend fun update(id: String, transform: (Parcel) -> Parcel) {
        store.updateData { parcels -> parcels.updateAndMerge(id, transform) }
    }
}

/**
 * Applies [transform] to parcel [id]. Parcels it now also goes by (its [Parcel.otherIds]) are the same
 * parcel tracked twice, e.g. a PostNL import of an Amazon order: those are dropped in favor of [id].
 */
internal fun List<Parcel>.updateAndMerge(id: String, transform: (Parcel) -> Parcel): List<Parcel> {
    val updated = map { if (it.id == id) transform(it) else it }
    val owner = updated.firstOrNull { it.id == id } ?: return updated
    return updated.filter { it.id == id || owner.otherIds.none { o -> it.matches(o.carrierId, o.code) } }
}
