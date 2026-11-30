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

    /** Returns false when the parcel was already tracked. */
    suspend fun add(carrierId: String, trackingCode: String, postcode: String?, label: String?): Boolean {
        val code = trackingCode.trim().uppercase()
        var added = false
        store.updateData { parcels ->
            added = parcels.none { it.carrierId == carrierId && it.trackingCode == code }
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

    /** No-op when the parcel was deleted in the meantime. */
    suspend fun update(id: String, transform: (Parcel) -> Parcel) {
        store.updateData { parcels -> parcels.map { if (it.id == id) transform(it) else it } }
    }
}
