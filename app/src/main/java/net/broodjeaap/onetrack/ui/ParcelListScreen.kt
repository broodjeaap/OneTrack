package net.broodjeaap.onetrack.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.broodjeaap.onetrack.OneTrackApp
import net.broodjeaap.onetrack.R
import net.broodjeaap.onetrack.carrier.Carrier
import net.broodjeaap.onetrack.data.Parcel
import net.broodjeaap.onetrack.data.ParcelStatus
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
    val sorted = remember(parcels) { parcels.sortedBy { it.archived } } // stable: archived last, order kept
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
                if (sorted.isEmpty()) {
                    item { Text("No parcels yet. Tap Add parcel.") }
                } else {
                    items(sorted, key = { it.id }) { parcel ->
                        ParcelCard(
                            parcel = parcel,
                            carrier = app.carriers.byId(parcel.carrierId),
                            otherIds = parcel.otherIds.filter { it.carrierId != parcel.carrierId } // same-shop items merged in
                                .map { "${app.carriers.byId(it.carrierId)?.displayName ?: it.carrierId} · ${it.code}" },
                            onArchive = { archived -> scope.launch { app.repository.update(parcel.id) { it.copy(archived = archived) } } },
                            onDelete = { scope.launch { app.repository.remove(parcel.id) } },
                            modifier = Modifier.animateItem(),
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
private fun ParcelCard(
    parcel: Parcel,
    carrier: Carrier?,
    otherIds: List<String>,
    onArchive: (Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(parcel.id) { mutableStateOf(false) }
    val brandColor = carrier?.brandColor ?: MaterialTheme.colorScheme.outline
    BrandedCard(
        color = brandColor,
        onClick = { expanded = !expanded },
        modifier = modifier.alpha(if (parcel.archived) 0.5f else 1f).animateContentSize(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // Amazon codes are "<orderId>/<itemId>"; the item id means nothing to the user.
                Text(parcel.trackingCode.substringBefore('/'), style = MaterialTheme.typography.titleMedium)
                val items = listOfNotNull(parcel.label) + parcel.moreItems
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = brandColor, fontWeight = FontWeight.Medium)) {
                            append(carrier?.displayName ?: parcel.carrierId)
                        }
                        if (items.size > 1) append(" · ${items.size} items") else parcel.label?.let { append(" · $it") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (items.size > 1) {
                    (if (expanded) items else items.take(1)).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
            StatusIcon(parcel)
        }
        if (expanded) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (parcel.statusText ?: if (parcel.lastChecked == null) "Not checked yet" else null)?.let { Text(it) }
                    otherIds.forEach { Text("Delivered by $it", style = MaterialTheme.typography.bodySmall) }
                    parcel.etaStart?.let { start ->
                        Text("Expected: " + formatTimestamp(start) + (parcel.etaEnd?.let { " – " + formatTimestamp(it) } ?: ""))
                    }
                    parcel.lastError?.let {
                        Text("Last check failed: $it", color = MaterialTheme.colorScheme.error)
                    }
                }
                if (parcel.archived) TextButton(onClick = { onArchive(false) }) { Text("Restore") }
                IconButton(onClick = { if (parcel.archived) onDelete() else onArchive(true) }) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        contentDescription = if (parcel.archived) "Delete" else "Archive",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

private val deliveredGreen = Color(0xFF2E7D32)

@Composable
private fun StatusIcon(parcel: Parcel) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val active = MaterialTheme.colorScheme.primary
    val (icon, description, tint) = if (parcel.lastError != null && parcel.status == ParcelStatus.UNKNOWN) {
        Triple(R.drawable.ic_status_error, "Check failed", MaterialTheme.colorScheme.error)
    } else {
        when (parcel.status) {
            ParcelStatus.UNKNOWN -> Triple(R.drawable.ic_status_unknown, "Status unknown", muted)
            ParcelStatus.PRE_TRANSIT -> Triple(R.drawable.ic_status_pending, "Not yet with carrier", muted)
            ParcelStatus.IN_TRANSIT -> Triple(R.drawable.ic_status_transit, "In transit", active)
            ParcelStatus.OUT_FOR_DELIVERY -> Triple(R.drawable.ic_status_out_for_delivery, "Out for delivery", active)
            ParcelStatus.DELIVERED -> Triple(R.drawable.ic_status_delivered, "Delivered", deliveredGreen)
            ParcelStatus.AWAITING_PICKUP -> Triple(R.drawable.ic_status_pickup, "Ready for pickup", active)
            ParcelStatus.DELIVERY_FAILED -> Triple(R.drawable.ic_status_delivery_failed, "Delivery failed", MaterialTheme.colorScheme.error)
            ParcelStatus.RETURNED -> Triple(R.drawable.ic_status_returned, "Returned to sender", muted)
            ParcelStatus.CANCELLED -> Triple(R.drawable.ic_status_cancelled, "Cancelled", muted)
        }
    }
    Icon(painterResource(icon), contentDescription = description, tint = tint)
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
