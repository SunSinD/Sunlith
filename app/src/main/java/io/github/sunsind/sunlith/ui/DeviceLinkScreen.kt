package io.github.sunsind.sunlith.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.sunsind.sunlith.R
import io.github.sunsind.sunlith.device.DeviceLink
import io.github.sunsind.sunlith.device.DeviceLinkAddressKind
import io.github.sunsind.sunlith.device.DeviceLinkChange
import io.github.sunsind.sunlith.device.DeviceLinkChangeAction
import io.github.sunsind.sunlith.device.DeviceLinkChangeField
import io.github.sunsind.sunlith.device.DeviceLinkDiagnostics
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

@Composable
fun DeviceLinkScreen(vm: SunlithViewModel) {
    val context = LocalContext.current
    val largeText = LocalDensity.current.fontScale > 1.3f
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val connection by DeviceLink.state.collectAsState()
    val activity by DeviceLink.activity.collectAsState()
    var page by rememberSaveable { mutableStateOf("connection") }
    var history by remember { mutableStateOf(emptyList<DeviceLinkChange>()) }
    var diagnostics by remember { mutableStateOf(DeviceLinkDiagnostics(null, null)) }
    // Null until the saved pairing is read. The last known answer is reused, so the screen never draws the
    // unpaired setup with every calendar first and then collapses to the shared ones.
    var paired by remember { mutableStateOf(DeviceLinkScreenMemory.paired) }
    var ids by rememberSaveable { mutableStateOf(if (DeviceLinkScreenMemory.paired == true) DeviceLinkScreenMemory.ids else emptySet()) }
    SideEffect {
        DeviceLinkScreenMemory.paired = paired
        if (paired == true) DeviceLinkScreenMemory.ids = ids
    }
    var hosts by remember { mutableStateOf(emptyList<String>()) }
    var addressKinds by remember { mutableStateOf(emptyMap<String, DeviceLinkAddressKind>()) }
    var tailscaleAddress by remember { mutableStateOf<Boolean?>(null) }
    var host by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var unpair by remember { mutableStateOf(false) }
    var sharedUri by remember { mutableStateOf<Uri?>(null) }
    var exportRequest by remember { mutableStateOf<Pair<Set<Long>, String>?>(null) }
    val pairingShareDirectory = remember(context.applicationContext) { File(context.applicationContext.cacheDir, PAIRING_SHARE_DIR) }
    fun providerUri(file: File): Uri? = try {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file, PAIRING_SHARE_NAME)
    } catch (_: Exception) { null }
    fun sharePairingUri(uri: Uri, useSelectedAddressHint: Boolean = false) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("Sunlith pairing", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, context.getString(R.string.connection_setup_share_title)))
            vm.message(context.getString(if (useSelectedAddressHint && addressKinds[host] == DeviceLinkAddressKind.TAILSCALE)
                R.string.connection_setup_share_hint else R.string.connection_setup_share_local_hint))
        } catch (_: ActivityNotFoundException) {
            vm.message(context.getString(R.string.device_link_no_share))
        }
    }
    val back = { if (page == "connection") vm.back() else page = "connection" }
    BackHandler(onBack = back)

    LaunchedEffect(activity, refresh) {
        val data = withContext(Dispatchers.IO) { DeviceLink.history(context) to DeviceLink.diagnostics(context) }
        history = data.first
        diagnostics = data.second
    }

    LaunchedEffect(refresh) {
        val data = withContext(Dispatchers.IO) {
            DeviceLink.isPaired(context) to DeviceLink.pairedCalendarIds(context)
        }
        if (data.first) ids = data.second
        paired = data.first
        // Re-offer the same pairing file after a restart without rotating its token; absent cache -> no button.
        if (data.first && sharedUri == null) {
            sharedUri = withContext(Dispatchers.IO) {
                DeviceLink.cachedPairingShare(context)?.let(::providerUri)
            }
        }
        if (!data.first) sharedUri = null
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, refresh) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val choices = withContext(Dispatchers.IO) { DeviceLink.addressChoices(context) }
                hosts = choices.map { it.host }
                addressKinds = choices.associate { it.host to it.kind }
                tailscaleAddress = choices.any { it.kind == DeviceLinkAddressKind.TAILSCALE }
                if (host !in hosts) host = hosts.firstOrNull().orEmpty()
                delay(2_000)
            }
        }
    }
    LaunchedEffect(connection.error) {
        connection.error?.let { vm.message(it) }
    }

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) DeviceLink.start(context)
        else vm.message(context.getString(R.string.device_link_notification_required), context.getString(R.string.action_open_settings)) { context.openAppSettings() }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val request = exportRequest
        exportRequest = null
        if (uri != null) {
            if (request == null) vm.message(context.getString(R.string.device_link_export_retry))
            else scope.launch {
                busy = true
                var created = false
                try {
                    withContext(Dispatchers.IO) {
                        val config = DeviceLink.createPairing(context, request.first, request.second)
                        created = true
                        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(config.toByteArray(Charsets.UTF_8)) }
                    }
                    paired = true
                    ids = request.first
                    sharedUri = uri
                    vm.message(context.getString(R.string.device_link_exported))
                } catch (c: CancellationException) {
                    if (created) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { DeviceLink.revoke(context) }
                    throw c
                } catch (_: Exception) {
                    if (created) withContext(Dispatchers.IO) { DeviceLink.revoke(context) }
                    paired = false
                    vm.message(context.getString(R.string.device_link_export_error))
                } finally {
                    busy = false
                }
            }
        }
    }

    // One tap: probe FileProvider BEFORE createPairing() (which rotates the token), then share from private cache.
    // No provider -> fall back to the save-file picker untouched, so no pairing is created for a cancelled picker.
    fun connectComputer() {
        if (busy || host.isBlank()) return
        // A calendar deleted while it was shared has no row left to untick.
        ids = ids.filter { id -> vm.calendars.any { it.id == id } }.toSet()
        if (ids.isEmpty()) return
        scope.launch {
            busy = true
            var created = false
            val pairingShareFile = File(pairingShareDirectory, "sunlith-pairing-${java.util.UUID.randomUUID()}.json")
            try {
                val uri = withContext(Dispatchers.IO) {
                    val dir = pairingShareDirectory
                    dir.mkdirs()
                    val probe = File(dir, ".probe")
                    val ready = try {
                        probe.writeBytes(ByteArray(0))
                        providerUri(probe) != null
                    } catch (_: Exception) { false } finally { probe.delete() }
                    if (!ready) return@withContext null
                    val config = DeviceLink.createPairing(context, ids.toSet(), host)
                    created = true
                    pairingShareFile.writeText(config, Charsets.UTF_8)
                    providerUri(pairingShareFile)
                }
                if (uri == null && !created) {
                    exportRequest = ids.toSet() to host
                    try { fileLauncher.launch(PAIRING_SHARE_NAME) }
                    catch (_: ActivityNotFoundException) { exportRequest = null; vm.message(context.getString(R.string.msg_no_file_picker)) }
                } else if (uri == null) {
                    withContext(Dispatchers.IO) { DeviceLink.revoke(context) }
                    paired = false
                    vm.message(context.getString(R.string.device_link_export_error))
                } else {
                    paired = true
                    sharedUri = uri
                    sharePairingUri(uri, useSelectedAddressHint = true)
                }
            } catch (c: CancellationException) {
                if (created) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    DeviceLink.revoke(context)
                }
                throw c
            } catch (_: Exception) {
                if (created) withContext(Dispatchers.IO) { DeviceLink.revoke(context) }
                paired = false
                vm.message(context.getString(R.string.device_link_export_error))
            } finally { busy = false }
        }
    }

    if (page == "history") {
        ConnectionHistoryScreen(history, busy, onBack = back, onClear = {
            scope.launch {
                busy = true
                try { withContext(Dispatchers.IO) { DeviceLink.clearHistory(context) } }
                catch (_: Exception) { vm.message(context.getString(R.string.device_link_failed)) }
                finally { busy = false }
            }
        })
        return
    }
    if (page == "details") {
        Scaffold(containerColor = p.background, topBar = { ScreenTopBar(stringResource(R.string.device_link_details), onNavigate = back) }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item { ConnectionDetail(stringResource(R.string.device_link_status), stringResource(if (connection.running) R.string.device_link_on else R.string.device_link_off)) }
                item { TailscaleStatus(tailscaleAddress) }
                item { ConnectionDetail(stringResource(R.string.device_link_paired_since), diagnostics.pairedAtMillis?.let { connectionDate(context, it) }
                    ?: stringResource(if (paired == true) R.string.device_link_older_pairing else R.string.device_link_not_paired)) }
                item { ConnectionDetail(stringResource(R.string.device_link_last_request), diagnostics.lastSuccessMillis?.let { connectionDate(context, it) } ?: stringResource(R.string.device_link_no_contact)) }
                item { ConnectionDetail(stringResource(R.string.device_link_address), hosts.joinToString("\n").ifBlank { context.getString(R.string.device_link_no_network) }) }
                item { Text(stringResource(R.string.device_link_details_help), color = p.muted, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        return
    }
    Scaffold(containerColor = p.background, topBar = {
        ScreenTopBar(stringResource(R.string.device_link_title), onNavigate = vm::back, actions = {
            if (!largeText) TextButton(onClick = { refresh++; vm.reload() }, enabled = !busy) { Text(stringResource(R.string.action_refresh)) }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 40.dp)) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (largeText) TextButton(onClick = { refresh++; vm.reload() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), enabled = !busy) {
                        Text(stringResource(R.string.action_refresh))
                    }
                    Text(stringResource(R.string.device_link_lead), color = p.muted, style = MaterialTheme.typography.bodyMedium)
                    TailscaleStatus(tailscaleAddress)
                    if (largeText) {
                        TextButton(onClick = { page = "history" }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.device_link_history)) }
                        TextButton(onClick = { page = "details" }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) { Text(stringResource(R.string.device_link_details)) }
                    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { page = "history" }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.device_link_history)) }
                        TextButton(onClick = { page = "details" }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.device_link_details)) }
                    }
                    if (paired == true) {
                        Text(stringResource(if (connection.running) R.string.device_link_on else R.string.device_link_off), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.connection_setup_paired_body), color = p.muted, style = MaterialTheme.typography.bodyMedium)
                        val startOrStop: () -> Unit = {
                            if (connection.running) DeviceLink.stop(context)
                            else if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else DeviceLink.start(context)
                        }
                        if (connection.running) {
                            Button(onClick = vm::openCalendar, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
                                Text(stringResource(R.string.connection_setup_open_calendar))
                            }
                            TextButton(onClick = startOrStop, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
                                Text(stringResource(R.string.device_link_stop))
                            }
                        } else {
                            Button(onClick = startOrStop, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
                                Text(stringResource(R.string.device_link_start))
                            }
                            TextButton(onClick = vm::openCalendar, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
                                Text(stringResource(R.string.connection_setup_open_calendar))
                            }
                        }
                        sharedUri?.let { uri ->
                            TextButton(onClick = { sharePairingUri(uri) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.connection_setup_share_again))
                            }
                        }
                        TextButton(onClick = { context.openAppSettings() }) { Text(stringResource(R.string.device_link_background)) }
                    } else if (paired == false) {
                        Text(stringResource(R.string.connection_setup_step1_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.connection_setup_step1_body), color = p.muted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (paired == false) {
                item { SectionTitle(stringResource(R.string.connection_setup_step2_title)) }
                item { Text(stringResource(R.string.connection_setup_step2_body), Modifier.padding(horizontal = 16.dp), color = p.muted, style = MaterialTheme.typography.bodyMedium) }
                item { Text(stringResource(R.string.device_link_consent), Modifier.padding(horizontal = 16.dp), color = p.muted, style = MaterialTheme.typography.bodySmall) }
            } else if (paired == true) {
                item { SectionTitle(stringResource(R.string.device_link_access)) }
            }
            if (paired != null) items(vm.calendars.filter { paired == false || it.id in ids }, key = { it.id }) { calendar ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(calendar.id in ids, enabled = paired == false && !busy, role = Role.Checkbox) {
                            ids = if (it) ids + calendar.id else ids - calendar.id
                        }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ColorDot(calendar.color)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(calendar.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (calendar.local) stringResource(R.string.calendar_on_device) else calendar.account,
                            color = p.muted, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                        )
                        if (!calendar.writable) Text(stringResource(R.string.calendar_read_only), color = p.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Checkbox(calendar.id in ids, onCheckedChange = null, enabled = paired == false && !busy,
                        colors = CheckboxDefaults.colors(checkedColor = p.accent, checkmarkColor = p.onAccent))
                }
            }
            if (paired == false) {
                if (!vm.hasSunlithCalendar) item {
                    TextButton(onClick = { vm.createLocalCalendar(showInApp = false) { ids = ids + it } }, enabled = !busy, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(stringResource(R.string.action_create_local))
                    }
                }
                item { SectionTitle(stringResource(R.string.connection_setup_step3_title)) }
                item { Text(stringResource(if (addressKinds[host] == DeviceLinkAddressKind.TAILSCALE)
                    R.string.connection_setup_step3_body else R.string.connection_setup_step3_local_body), Modifier.padding(horizontal = 16.dp), color = p.muted, style = MaterialTheme.typography.bodyMedium) }
                if (hosts.isEmpty()) item {
                    Text(stringResource(R.string.device_link_no_network), Modifier.padding(16.dp), color = p.muted)
                } else if (hosts.size == 1) item {
                    // Default is already the best address; show it in words instead of a one-item radio list.
                    Text(stringResource(R.string.connection_setup_address_one, hosts.first(), stringResource(addressKindRes(addressKinds[hosts.first()]))),
                        Modifier.padding(horizontal = 16.dp), color = p.muted, style = MaterialTheme.typography.bodyMedium)
                } else {
                    // Several reachable addresses: keep the user's choice, best (Tailscale) first and pre-selected.
                    item { Text(stringResource(R.string.device_link_address), Modifier.padding(horizontal = 16.dp), color = p.muted, style = MaterialTheme.typography.bodyMedium) }
                    item {
                        Column(Modifier.selectableGroup()) {
                            hosts.forEach { address ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(address == host, enabled = !busy, role = Role.RadioButton) { host = address }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(address == host, onClick = null, enabled = !busy, colors = RadioButtonDefaults.colors(selectedColor = p.accent, unselectedColor = p.faint))
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(address)
                                        Text(stringResource(addressKindRes(addressKinds[address])), color = p.muted, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { connectComputer() },
                            enabled = !busy && ids.isNotEmpty() && ids.any { id -> vm.calendars.any { it.id == id && it.writable } } && host.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.connection_setup_connect_computer))
                        }
                        TextButton(onClick = vm::openCalendar, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.connection_setup_open_calendar))
                        }
                    }
                }
            } else if (paired == true) item {
                TextButton(onClick = { unpair = true }, enabled = !busy, modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.device_link_unpair))
                }
            }
            if (paired != null) item {
                HorizontalDivider(color = p.line, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                TextButton(onClick = { context.openUrl("https://github.com/SunSinD/Sunlith/blob/main/docs/AI-INTEGRATION.md#direct-phone-connection", vm) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(R.string.device_link_guide))
                }
            }
        }
    }
    if (unpair) AlertDialog(
        onDismissRequest = { unpair = false }, containerColor = p.surface,
        title = { Text(stringResource(R.string.device_link_unpair)) },
        text = { Text(stringResource(R.string.device_link_unpair_body)) },
        confirmButton = { TextButton(onClick = {
            unpair = false
            scope.launch {
                busy = true
                try {
                    withContext(Dispatchers.IO) { DeviceLink.revoke(context) }
                    paired = false
                    sharedUri = null
                    refresh++
                    vm.message(context.getString(R.string.device_link_unpaired))
                } catch (_: Exception) { vm.message(context.getString(R.string.device_link_failed)) }
                finally { busy = false }
            }
        }) { Text(stringResource(R.string.device_link_unpair)) } },
        dismissButton = { TextButton(onClick = { unpair = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Last pairing answer in this process, so reopening the screen starts in the right state. */
private object DeviceLinkScreenMemory {
    var paired: Boolean? = null
    var ids: Set<Long> = emptySet()
}

private const val PAIRING_SHARE_DIR = "pairing-share"
private const val PAIRING_SHARE_NAME = "sunlith-pairing.json"

private fun addressKindRes(kind: DeviceLinkAddressKind?): Int = when (kind) {
    DeviceLinkAddressKind.TAILSCALE -> R.string.connection_setup_address_tailscale
    DeviceLinkAddressKind.VPN -> R.string.connection_setup_address_other_vpn
    else -> R.string.connection_setup_address_wifi
}

private fun connectionDate(context: android.content.Context, millis: Long): String = DateUtils.formatDateTime(
    context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR,
)

@Composable
private fun TailscaleStatus(detected: Boolean?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.connection_tailscale), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(when (detected) {
            true -> R.string.connection_tailscale_detected
            false -> R.string.connection_tailscale_missing
            null -> R.string.connection_tailscale_checking
        }), Modifier.weight(1f), color = LocalPalette.current.muted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ConnectionDetail(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = LocalPalette.current.muted)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ConnectionHistoryScreen(history: List<DeviceLinkChange>, busy: Boolean, onBack: () -> Unit, onClear: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    Scaffold(containerColor = p.background, topBar = {
        ScreenTopBar(stringResource(R.string.device_link_history), onNavigate = onBack, actions = {
            if (history.isNotEmpty()) TextButton(onClick = { confirmClear = true }, enabled = !busy) { Text(stringResource(R.string.device_link_history_clear)) }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { Text(stringResource(R.string.device_link_history_help), Modifier.padding(16.dp), color = p.muted, style = MaterialTheme.typography.bodyMedium) }
            if (history.isEmpty()) item { Text(stringResource(R.string.device_link_history_empty), Modifier.padding(16.dp), color = p.muted) }
            items(history) { change ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val title = change.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.untitled)
                    Text(when (change.action) {
                        DeviceLinkChangeAction.CREATE -> stringResource(R.string.device_link_history_added, title)
                        DeviceLinkChangeAction.UPDATE -> stringResource(R.string.device_link_history_edited, title)
                        DeviceLinkChangeAction.DELETE -> stringResource(R.string.device_link_history_deleted, title)
                        DeviceLinkChangeAction.IMPORT -> stringResource(R.string.device_link_history_imported, change.imported, change.duplicates, change.skipped)
                    }, style = MaterialTheme.typography.bodyLarge)
                    Text(connectionDate(context, change.atMillis), color = p.muted, style = MaterialTheme.typography.bodySmall)
                    if (change.fields.isNotEmpty()) Text(change.fields.joinToString(", ") { field -> context.getString(when (field) {
                        DeviceLinkChangeField.TITLE -> R.string.device_link_field_title
                        DeviceLinkChangeField.DESCRIPTION -> R.string.device_link_field_description
                        DeviceLinkChangeField.LOCATION -> R.string.device_link_field_location
                        DeviceLinkChangeField.TIME -> R.string.device_link_field_time
                        DeviceLinkChangeField.RECURRENCE -> R.string.device_link_field_recurrence
                        DeviceLinkChangeField.REMINDERS -> R.string.device_link_field_reminders
                    }) }, color = p.muted, style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider(color = p.line, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, containerColor = p.surface,
        title = { Text(stringResource(R.string.device_link_history_clear)) },
        text = { Text(stringResource(R.string.device_link_history_clear_body)) },
        confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }, enabled = !busy) { Text(stringResource(R.string.device_link_history_clear)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
}
