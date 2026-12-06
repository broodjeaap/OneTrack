package net.broodjeaap.onetrack.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.broodjeaap.onetrack.OneTrackApp
import net.broodjeaap.onetrack.R
import net.broodjeaap.onetrack.carrier.Carrier
import net.broodjeaap.onetrack.data.AccountState
import net.broodjeaap.onetrack.refresh.DAILY_SYNC_HOUR
import net.broodjeaap.onetrack.refresh.SYNC_WORK
import net.broodjeaap.onetrack.refresh.syncAccountsNow
import net.broodjeaap.onetrack.refresh.userError
import net.broodjeaap.onetrack.refresh.workActive

@Composable
internal fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarriersScreen(app: OneTrackApp, onBack: () -> Unit, onLogin: (Carrier) -> Unit) {
    BackHandler(onBack = onBack)
    val accounts by app.accounts.accounts.collectAsState(initial = emptyMap())
    val syncing by remember { workActive(app, SYNC_WORK) }.collectAsState(initial = false)
    val scope = rememberCoroutineScope()
    // Carrier id: null while logging out, else why it failed.
    val logouts = remember { mutableStateMapOf<String, String?>() }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Carriers") }, navigationIcon = { BackButton(onBack) }) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.padding(innerPadding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(app.carriers.all, key = { it.id }) { carrier ->
                CarrierCard(
                    carrier = carrier,
                    state = accounts[carrier.id] ?: AccountState(),
                    checking = syncing,
                    loggingOut = carrier.id in logouts && logouts[carrier.id] == null,
                    logoutError = logouts[carrier.id],
                    onLogin = { onLogin(carrier) },
                    onLogout = {
                        logouts[carrier.id] = null
                        scope.launch {
                            val error = userError("Timed out logging out") { app.carriers.logout(carrier) }
                            if (error == null) {
                                app.accounts.update(carrier.id) { it.copy(connected = false, lastError = null) }
                                logouts.remove(carrier.id)
                            } else {
                                logouts[carrier.id] = error
                            }
                        }
                    },
                )
            }
            item {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Logged-in accounts are checked daily around %02d:00 for new parcels.".format(DAILY_SYNC_HOUR),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = { syncAccountsNow(app) },
                        enabled = !syncing && accounts.values.any { it.connected },
                    ) { Text(if (syncing) "Checking accounts…" else "Check accounts now") }
                }
            }
        }
    }
}

@Composable
private fun CarrierCard(
    carrier: Carrier,
    state: AccountState,
    checking: Boolean,
    loggingOut: Boolean,
    logoutError: String?,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    BrandedCard(carrier.brandColor) {
        Text(carrier.displayName, style = MaterialTheme.typography.titleMedium, color = carrier.brandColor)
        if (carrier.accountUrl == null) {
            Text("Tracking only, no account support", style = MaterialTheme.typography.bodySmall)
            return@BrandedCard
        }
        when {
            checking -> Text("Checking…")
            !state.connected -> Text("Not logged in")
            state.lastError == null -> Text("Logged in")
        }
        state.lastSync?.let { Text("Last check: ${formatMillis(it)}", style = MaterialTheme.typography.bodySmall) }
        state.lastError?.let { Text("Last check failed: $it", color = MaterialTheme.colorScheme.error) }
        logoutError?.let { Text("Log out failed: $it", color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onLogin) { Text(if (state.connected) "Open account" else "Log in") }
            if (state.connected) TextButton(onClick = onLogout, enabled = !loggingOut) { Text(if (loggingOut) "Logging out…" else "Log out") }
        }
    }
}
