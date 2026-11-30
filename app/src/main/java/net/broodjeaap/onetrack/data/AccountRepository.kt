package net.broodjeaap.onetrack.data

import android.content.Context
import androidx.datastore.dataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

@Serializable
data class AccountState(
    val connected: Boolean = false,
    val lastSync: Long? = null, // epoch millis of last successful sync
    val lastError: String? = null,
    /** Tracking codes already offered by this account, so parcels the user deleted are not re-imported. */
    val imported: List<String> = emptyList(),
)

private val Context.accountStore by dataStore(
    fileName = "accounts.json",
    serializer = JsonSerializer(MapSerializer(String.serializer(), AccountState.serializer()), emptyMap()),
)

/** Account state per carrier id. */
class AccountRepository(context: Context) {
    private val store = context.accountStore

    val accounts: Flow<Map<String, AccountState>> = store.data

    suspend fun update(carrierId: String, transform: (AccountState) -> AccountState) {
        store.updateData { it + (carrierId to transform(it[carrierId] ?: AccountState())) }
    }

    suspend fun clear() {
        store.updateData { emptyMap() }
    }
}
