package net.broodjeaap.onetrack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.broodjeaap.onetrack.OneTrackApp
import net.broodjeaap.onetrack.carrier.Carrier
import net.broodjeaap.onetrack.data.Parcel
import net.broodjeaap.onetrack.refresh.MANUAL_WORK
import net.broodjeaap.onetrack.refresh.refreshNow
import net.broodjeaap.onetrack.refresh.workActive
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

private val timestampFormat = DateTimeFormatter.ofPattern("EEE d MMM HH:mm")

internal fun formatMillis(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(timestampFormat)

private fun formatTimestamp(iso: String): String = try {
    OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).format(timestampFormat)
} catch (_: DateTimeParseException) {
    try {
        LocalDateTime.parse(iso).format(timestampFormat)
    } catch (_: DateTimeParseException) {
        iso
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParcelListScreen(app: OneTrackApp, onOpenCarriers: () -> Unit) {
    val parcels by app.repository.parcels.collectAsState(initial = emptyList())
    val refreshing by remember { workActive(app, MANUAL_WORK) }.collectAsState(initial = false)
    val scope = rememberCoroutineScope()
    var showAdd by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("OneTrack") },
                actions = { TextButton(onClick = onOpenCarriers) { Text("Carriers") } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { showAdd = true }) { Text("Add parcel") }
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshNow(app) },
            modifier = Modifier.padding(innerPadding).fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (parcels.isEmpty()) {
                    item { Text("No parcels yet. Tap Add parcel.") }
                } else {
                    items(parcels, key = { it.id }) { parcel ->
                        ParcelCard(
                            parcel = parcel,
                            carrierName = app.carriers.byId(parcel.carrierId)?.displayName ?: parcel.carrierId,
                            onDelete = { scope.launch { app.repository.remove(parcel.id) } },
                        )
                    }
                }
            }
        }
    }

    if (showAdd) {
        AddParcelDialog(
            carriers = app.carriers.all,
            onAdd = { carrierId, code, postcode, label ->
                scope.launch {
                    app.repository.add(carrierId, code, postcode, label)
                    refreshNow(app)
                }
                showAdd = false
            },
            onDismiss = { showAdd = false },
        )
    }
}

@Composable
private fun ParcelCard(parcel: Parcel, carrierName: String, onDelete: () -> Unit) {
    var expanded by rememberSaveable(parcel.id) { mutableStateOf(false) }
    Card(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(parcel.label ?: parcel.trackingCode, style = MaterialTheme.typography.titleMedium)
            Text("$carrierName · ${parcel.trackingCode}", style = MaterialTheme.typography.bodySmall)
            (parcel.statusText ?: if (parcel.lastChecked == null) "Not checked yet" else null)?.let { Text(it) }
            parcel.etaStart?.let { start ->
                Text("Expected: " + formatTimestamp(start) + (parcel.etaEnd?.let { " – " + formatTimestamp(it) } ?: ""))
            }
            parcel.lastError?.let {
                Text("Last check failed: $it", color = MaterialTheme.colorScheme.error)
            }
            if (expanded) {
                parcel.events.forEach { event ->
                    Column(Modifier.padding(top = 4.dp)) {
                        Text(formatTimestamp(event.timestamp), style = MaterialTheme.typography.labelSmall)
                        Text(event.description)
                    }
                }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

private val postcodeRegex = Regex("""\d{4}\s?[A-Za-z]{2}""")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddParcelDialog(
    carriers: List<Carrier>,
    onAdd: (carrierId: String, code: String, postcode: String?, label: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var carrierId by rememberSaveable { mutableStateOf(carriers.first().id) }
    var code by rememberSaveable { mutableStateOf("") }
    var postcode by rememberSaveable { mutableStateOf("") }
    var label by rememberSaveable { mutableStateOf("") }
    val needsPostcode = carriers.first { it.id == carrierId }.needsPostcode
    val valid = code.isNotBlank() && (!needsPostcode || postcode.trim().matches(postcodeRegex))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add parcel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    carriers.forEach { carrier ->
                        FilterChip(
                            selected = carrier.id == carrierId,
                            onClick = { carrierId = carrier.id },
                            label = { Text(carrier.displayName) },
                        )
                    }
                }
                OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Tracking code") }, singleLine = true)
                if (needsPostcode) {
                    OutlinedTextField(value = postcode, onValueChange = { postcode = it }, label = { Text("Postcode") }, singleLine = true)
                }
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Label (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onAdd(carrierId, code, postcode.takeIf { needsPostcode }, label) }) {
                Text("Add")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
