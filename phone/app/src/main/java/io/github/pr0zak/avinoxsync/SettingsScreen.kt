package io.github.pr0zak.avinoxsync

import androidx.compose.ui.text.font.FontWeight
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Everything that isn't day-to-day: syncing, dashboard, backup, integrations, app version, diagnostics. */
@Composable
fun SettingsScreen(shown: Boolean = true, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()

    val syncState by SyncState.state.collectAsState()
    val syncing = syncState.running
    val last = if (syncing) (syncState.message ?: "Syncing…") else prefs.lastResult
    var bikeAuto by remember { mutableStateOf(prefs.bikeDownloads) }
    var notifyCharged by remember { mutableStateOf(prefs.notifyCharged) }
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var resolving by remember { mutableStateOf(false) }
    var healthTesting by remember { mutableStateOf(false) }
    var healthTest by remember { mutableStateOf<ConnectionTest.Outcome?>(null) }
    var hrMax by remember { mutableStateOf(if (prefs.hrMax > 0) prefs.hrMax.toString() else "") }
    var hrSaved by remember { mutableStateOf(false) }
    var backupFolderName by remember { mutableStateOf<String?>(null) }
    var backupFolderChecked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        backupFolderName = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.pr0zak.avinoxsync.store.Backup.folderName(context) }
        backupFolderChecked = true
    }
    var backupBusy by remember { mutableStateOf(false) }
    var backupNote by remember { mutableStateOf<String?>(null) }
    var backups by remember { mutableStateOf<List<io.github.pr0zak.avinoxsync.store.Backup.Item>?>(null) }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        backupNote = try {
            io.github.pr0zak.avinoxsync.store.Backup.setFolder(context, uri)
            backupFolderName = io.github.pr0zak.avinoxsync.store.Backup.folderName(context)
            backupFolderChecked = true
            "Folder chosen. The first backup runs with the next sync, or tap Back up now."
        } catch (e: SecurityException) {
            "This folder does not allow lasting access; choose another."
        }
    }
    var dashNote by remember { mutableStateOf<String?>(null) }
    var dashWant by remember { mutableStateOf<Boolean?>(null) }
    var dashCode by remember { mutableStateOf(io.github.pr0zak.avinoxsync.web.DashboardServer.passcode(context)) }
    var archiveBusy by remember { mutableStateOf(false) }
    var archiveNote by remember { mutableStateOf<String?>(null) }
    var pendingSettings by remember { mutableStateOf<io.github.pr0zak.avinoxsync.store.Archive.Settings?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        archiveBusy = true
        archiveNote = "Exporting…"
        scope.launch {
            archiveNote = try {
                val r = context.contentResolver.openOutputStream(uri)?.use { io.github.pr0zak.avinoxsync.store.Archive.export(context, it) }
                if (r == null) "Could not write the file." else "Exported ${r.rides} rides, ${r.gpx} GPX tracks and ${r.fit} FIT files."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                "Export failed (${e.javaClass.simpleName})."
            } finally {
                archiveBusy = false
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        archiveBusy = true
        archiveNote = "Importing…"
        scope.launch {
            archiveNote = try {
                val r = context.contentResolver.openInputStream(uri)?.use { io.github.pr0zak.avinoxsync.store.Archive.import(context, it) }
                if (r == null) "Could not read the file." else {
                    pendingSettings = r.settings
                    r.message
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                "Import failed (${e.javaClass.simpleName})."
            } finally {
                archiveBusy = false
                SyncWidget.refresh(context)
            }
        }
    }
    var healthUrlField by remember { mutableStateOf(prefs.healthUrl) }
    var healthToken by remember { mutableStateOf("") }
    var hasHealthToken by remember {
        mutableStateOf(io.github.pr0zak.avinoxsync.SecretStore(context).get(io.github.pr0zak.avinoxsync.SecretStore.HEALTH_TOKEN) != null)
    }
    var healthNote by remember { mutableStateOf<String?>(null) }
    var healthBusy by remember { mutableStateOf(false) }

    backups?.let { list ->
        AlertDialog(
            onDismissRequest = { backups = null },
            title = { Text("Restore from a backup") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (list.isEmpty()) Text("No backups in the folder.")
                    Text("Adds the rides from the backup; nothing on the phone is deleted.", style = MaterialTheme.typography.bodySmall, color = Avx.c.ink2)
                    for (b in list) {
                        TextButton(onClick = {
                            backups = null
                            backupBusy = true; backupNote = "Restoring…"
                            scope.launch {
                                try {
                                    val r = io.github.pr0zak.avinoxsync.store.Backup.restore(context, b)
                                    pendingSettings = r.settings
                                    backupNote = r.message
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    backupNote = "Restore failed (${e.javaClass.simpleName})."
                                } finally {
                                    backupBusy = false
                                    SyncWidget.refresh(context)
                                }
                            }
                        }) { Text(b.name.removePrefix("zevosync-backup-").removePrefix("avinox-backup-").removePrefix("avinox-rides-").removeSuffix(".zip") + if (b.size > 0) "  ·  ${b.size / 1_000_000} MB" else "") }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { backups = null }) { Text("Cancel") } },
        )
    }

    pendingSettings?.let { st ->
        AlertDialog(
            onDismissRequest = { pendingSettings = null },
            title = { Text("Use the settings from the file?") },
            text = {
                Text(listOfNotNull(
                    st.suspensionJson?.let { "The suspension setup on this phone is replaced by the one in the file." },
                    st.hrMax?.let { "Max heart rate becomes $it bpm." },
                ).joinToString(" "))
            },
            confirmButton = {
                TextButton(onClick = {
                    io.github.pr0zak.avinoxsync.store.Archive.applySettings(context, st)
                    st.hrMax?.let { hrMax = it.toString() }
                    pendingSettings = null
                    archiveNote = (archiveNote ?: "") + " Settings from the file applied."
                }) { Text("Use them") }
            },
            dismissButton = { TextButton(onClick = { pendingSettings = null }) { Text("Keep mine") } },
        )
    }

    Scaffold(
        topBar = { if (onBack != null) Bar("Settings", null, onBack) },
        containerColor = Avx.c.app,
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (onBack == null) AppHead("Settings") { DisplayToggles() }
            // ---- syncing
            Section(Icons.Filled.Sync, "Syncing") {
                ToggleRow(
                    "Download rides from the bike",
                    if (prefs.lastBikeSyncAt > 0) "${Units.dateTime(prefs.lastBikeSyncAt)} — ${prefs.lastBikeResult.removePrefix("bike: ")}"
                    else "Over Bluetooth when the bike is on and nearby",
                    bikeAuto,
                ) { bikeAuto = it; prefs.bikeDownloads = it }
                ToggleRow(
                    "Notify when charged",
                    "When the battery reaches the max charge",
                    notifyCharged,
                ) { on ->
                    notifyCharged = on
                    prefs.notifyCharged = on
                    if (on && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        prefs.askedNotifications = true
                        notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                Divider()
                Text("Last sync", style = MaterialTheme.typography.labelLarge, color = Avx.c.ink2)
                Text(last, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(shape = AvxButtonShape, enabled = !syncing, onClick = {
                        SyncWorker.syncNow(context)
                    }) {
                        if (syncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        else Icon(Icons.Filled.Sync, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (syncing) "Syncing…" else "Sync now")
                    }
                    if (syncing) OutlinedButton(shape = AvxButtonShape, enabled = !syncState.stopping, onClick = { SyncState.cancel() }) { Text("Cancel") }
                }
                Hint("Every 15 min on Wi-Fi.")
            }

            // ---- the dashboard served from this phone
            Section(Icons.Filled.Language, "Dashboard") {
                val running = io.github.pr0zak.avinoxsync.web.DashboardService.running
                val dashStatus = io.github.pr0zak.avinoxsync.web.DashboardService.status
                // The service starts and stops in the background: show the state asked for until it
                // has, and ignore taps meanwhile, so a second tap cannot start it twice.
                LaunchedEffect(running, dashStatus) { dashWant = null }
                LaunchedEffect(dashWant) { if (dashWant != null) { kotlinx.coroutines.delay(8000); dashWant = null } }
                val dashOn = dashWant ?: (running != null)
                ToggleRow("Dashboard on Wi-Fi", if (dashWant == true && running == null) "Turning on…" else if (dashOn) "On" else "Off", dashOn) { on ->
                    if (dashWant != null) return@ToggleRow
                    dashWant = on
                    if (on) {
                        io.github.pr0zak.avinoxsync.web.DashboardService.status = null
                        io.github.pr0zak.avinoxsync.web.DashboardService.start(context)?.let { dashCode = it }
                    } else io.github.pr0zak.avinoxsync.web.DashboardService.stop(context)
                }
                if (running != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = Avx.c.good)
                    Spacer(Modifier.width(8.dp))
                    // Tap opens the dashboard in this phone's browser.
                    Text(
                        running, style = MaterialTheme.typography.bodyLarge, color = Avx.c.accent,
                        modifier = Modifier.weight(1f).clickable(onClickLabel = "Open the dashboard") {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(running)))
                        },
                    )
                    IconButton(onClick = { copyText(context, "Dashboard address", running); dashNote = "Address copied" }) {
                        Icon(Icons.Filled.ContentCopy, "Copy the address", Modifier.size(20.dp))
                    }
                }
                Hint("Same Wi-Fi only, unencrypted. Turns off after 60 min idle. A new passcode and port each time it turns on.")
                io.github.pr0zak.avinoxsync.web.DashboardService.status?.let { Hint(it) }
                if (running != null) {
                    val visit = io.github.pr0zak.avinoxsync.web.DashboardService.lastVisit
                    val ownIp = running.removePrefix("http://").substringBefore(':')
                    Hint(visit?.let { v -> "Last visit from ${v.address}${if (v.address == ownIp) " (this phone)" else ""} at ${Units.time(v.at)}" }
                        ?: "No visits since it turned on")
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.text.selection.SelectionContainer(Modifier.weight(1f)) {
                        Text("Passcode: $dashCode", style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
                    }
                    IconButton(onClick = { copyText(context, "Dashboard passcode", dashCode, sensitive = true); dashNote = "Passcode copied" }) {
                        Icon(Icons.Filled.ContentCopy, "Copy the passcode", Modifier.size(20.dp))
                    }
                }
                dashNote?.let { Hint(it) }

                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        dashCode = io.github.pr0zak.avinoxsync.web.DashboardServer.newPasscode(context)
                        io.github.pr0zak.avinoxsync.web.DashboardService.dropSessions() // every browser signs in again
                    }) { Text("New passcode") }
                }
            }

            Section(Icons.Filled.Straighten, "Display") {
                ToggleRow("Metric units", if (Units.metric) "km, km/h, m, °C, kg" else "mi, mph, ft, °F, lb", Units.metric) {
                    Units.metric = it; prefs.metric = it; SyncWidget.refresh(context)
                }
                Hint("The dashboard follows these, and its switches change them here. Air pressure stays in psi.")
                Spacer(Modifier.height(10.dp))
                Text("Theme", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to "Same as phone", "light" to "Light", "dark" to "Dark").forEach { (k, label) ->
                        val on = ThemeMode.choice == k
                        val pick = { ThemeMode.choice = k; prefs.theme = k }
                        if (on) Button(shape = AvxButtonShape, onClick = pick) { Text(label) } else OutlinedButton(shape = AvxButtonShape, onClick = pick) { Text(label) }
                    }
                }
            }

            // ---- all rides in one file
            Section(Icons.Filled.Archive, "Rides file") {
                Hint("All rides in one zip, with GPX tracks and FIT files. No keys.")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(shape = AvxButtonShape, enabled = !archiveBusy, onClick = {
                        exportLauncher.launch("zevosync-rides-${java.time.LocalDate.now()}.zip")
                    }) { Text("Export") }
                    OutlinedButton(shape = AvxButtonShape, enabled = !archiveBusy, onClick = {
                        importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                    }) { Text("Import") }
                    if (archiveBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                archiveNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
            }

            // ---- daily backup to a folder
            Section(Icons.Filled.Backup, "Backup") {
                val folderLost = backupFolderChecked && backupFolderName == null && prefs.backupFolder.isNotEmpty()
                StatusLine(
                    ok = backupFolderName != null, neutral = backupFolderName == null && !folderLost,
                    text = when {
                        backupFolderName != null -> "Folder: $backupFolderName"
                        folderLost -> "The backup folder can no longer be opened"
                        else -> "No folder chosen"
                    },
                )
                Hint("Daily. Newest ${io.github.pr0zak.avinoxsync.store.Backup.KEEP} kept.")
                if (prefs.lastBackupResult.isNotEmpty()) Hint(
                    if (prefs.lastBackupAt > 0) "Last: ${Units.dateTime(prefs.lastBackupAt)} — ${prefs.lastBackupResult}" else "Last: ${prefs.lastBackupResult}",
                )
                Spacer(Modifier.height(10.dp))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(shape = AvxButtonShape, enabled = !backupBusy, onClick = { folderLauncher.launch(null) }) {
                        Text(if (backupFolderName == null) "Choose folder" else "Change folder")
                    }
                    if (backupFolderName != null || folderLost) {
                        TextButton(enabled = !backupBusy, onClick = {
                            backupBusy = true; backupNote = "Backing up…"
                            scope.launch {
                                backupNote = io.github.pr0zak.avinoxsync.store.Backup.run(context, force = true).message
                                backupBusy = false
                            }
                        }) { Text("Back up now") }
                        TextButton(enabled = !backupBusy, onClick = {
                            backupBusy = true
                            scope.launch {
                                try {
                                    val l = io.github.pr0zak.avinoxsync.store.Backup.list(context)
                                    if (l == null) backupNote = "The backup folder could not be read." else backups = l
                                } finally { backupBusy = false }
                            }
                        }) { Text("Restore…") }
                        TextButton(enabled = !backupBusy, onClick = {
                            io.github.pr0zak.avinoxsync.store.Backup.setFolder(context, null)
                            backupFolderName = null; backupNote = "Backups off."
                        }) { Text("Turn off") }
                    }
                }
                backupNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
            }

            // ---- heart-rate zones
            Section(Icons.Filled.Favorite, "Heart rate") {
                OutlinedTextField(
                    value = hrMax, onValueChange = { v -> hrMax = v.filter { it.isDigit() }.take(3); hrSaved = false },
                    label = { Text("Max heart rate (bpm)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(shape = AvxButtonShape, onClick = {
                        prefs.hrMax = hrMax.toIntOrNull()?.takeIf { it in 100..250 } ?: 0
                        hrMax = if (prefs.hrMax > 0) prefs.hrMax.toString() else ""
                        hrSaved = true
                    }) { Text("Save") }
                    if (hrSaved) Text("Saved", color = Avx.c.good, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 10.dp))
                }
                Hint("Empty: highest in the rides.")
            }

            // ---- integrations: services each ride is sent to
            Section(Icons.Filled.Hub, "Integrations") {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.MonitorHeart, null, Modifier.size(20.dp), tint = Avx.c.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(io.github.pr0zak.avinoxsync.integrations.Integrations.ALL.first { it.id == "health" }.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(if (prefs.healthUrl.isNotBlank()) "On" else "Off", style = MaterialTheme.typography.labelLarge,
                        color = if (prefs.healthUrl.isNotBlank()) Avx.c.good else Avx.c.ink2)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = healthUrlField, onValueChange = { healthUrlField = it; healthNote = null },
                    label = { Text("Address") }, placeholder = { Text("health.lan:8000") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = healthToken, onValueChange = { healthToken = it; healthNote = null },
                    label = { Text(if (hasHealthToken) "Token (saved; type to replace)" else "Token") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    // A password field: the keyboard does not suggest or learn the token.
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                )
                Spacer(Modifier.height(10.dp))
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(shape = AvxButtonShape, enabled = !healthBusy && !resolving, onClick = { resolving = true; scope.launch {
                        val secrets = io.github.pr0zak.avinoxsync.SecretStore(context)
                        val token = healthToken.trim()
                        val url = Address.resolve(healthUrlField, "/")
                        resolving = false
                        when {
                            url == null -> healthNote = "The address is not an http or https address."
                            token.isNotEmpty() && !io.github.pr0zak.avinoxsync.SecretStore.isHeaderSafe(token) ->
                                healthNote = "The token has spaces or characters a token does not have."
                            else -> {
                                prefs.healthUrl = url
                                healthUrlField = url
                                if (token.isNotEmpty()) secrets.put(io.github.pr0zak.avinoxsync.SecretStore.HEALTH_TOKEN, token)
                                if (url.isEmpty()) secrets.put(io.github.pr0zak.avinoxsync.SecretStore.HEALTH_TOKEN, null)
                                hasHealthToken = secrets.get(io.github.pr0zak.avinoxsync.SecretStore.HEALTH_TOKEN) != null
                                healthToken = ""
                                healthNote = "Saved"
                            }
                        }
                    } }) { Text("Save") }
                    TextButton(enabled = !healthTesting && healthUrlField.isNotBlank(), onClick = {
                        healthTesting = true
                        healthTest = null
                        // The typed token, else the saved one.
                        val t = healthToken.trim().ifEmpty {
                            io.github.pr0zak.avinoxsync.SecretStore(context).get(io.github.pr0zak.avinoxsync.SecretStore.HEALTH_TOKEN).orEmpty()
                        }
                        scope.launch {
                            healthTest = ConnectionTest.healthServer(healthUrlField, t)
                            healthTesting = false
                        }
                    }) { Text(if (healthTesting) "Testing…" else "Test") }
                    if (hasHealthToken) TextButton(enabled = !healthBusy, onClick = {
                        io.github.pr0zak.avinoxsync.SecretStore(context).put(io.github.pr0zak.avinoxsync.SecretStore.HEALTH_TOKEN, null)
                        hasHealthToken = false
                        healthNote = "Token removed"
                    }) { Text("Remove token") }
                    if (prefs.healthUrl.isNotBlank()) TextButton(enabled = !healthBusy, onClick = {
                        healthBusy = true
                        scope.launch {
                            try {
                                val r = io.github.pr0zak.avinoxsync.store.HealthPush.run(context, all = true)
                                healthNote = r.error ?: ("${r.pushed} sent" + if (r.failed > 0) ", ${r.failed} failed" else "")
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                healthNote = "Sending failed (${e.javaClass.simpleName})."
                            } finally {
                                healthBusy = false
                            }
                        }
                    }) { Text(if (healthBusy) "Sending…" else "Send all rides") }
                }
                healthTest?.let { TestResult(it) }
                healthNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
                Hint("Sent after each sync.")
                Divider()
                HomeAssistantSettings(prefs, shown)
                Divider()
                MqttSettings(prefs)
                Divider()
                Text("Planned", style = MaterialTheme.typography.labelLarge, color = Avx.c.ink2)
                for (i in io.github.pr0zak.avinoxsync.integrations.Integrations.ALL.filter { !it.built }) {
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(i.name, style = MaterialTheme.typography.bodyLarge, color = Avx.c.ink2)
                        }
                        Text("Not built yet", style = MaterialTheme.typography.labelMedium, color = Avx.c.mute)
                    }
                }
            }

            // ---- app version and updates
            Section(Icons.Filled.SystemUpdate, "App") { AppUpdate(prefs) }

            // ---- diagnostics: the app log and the Debug data page
            Diagnostics()

            Spacer(Modifier.height(16.dp))
        }
    }
}

/** A test's outcome: a check or a warning sign and the sentence. */
@Composable
internal fun TestResult(o: ConnectionTest.Outcome) = Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(if (o.ok) Icons.Filled.CheckCircle else Icons.Filled.Warning, null, Modifier.size(18.dp), tint = if (o.ok) Avx.c.good else Avx.c.warn)
    Spacer(Modifier.width(6.dp))
    Text(o.message, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Section(icon: ImageVector, title: String, action: @Composable () -> Unit = {}, content: @Composable SectionScope.() -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Avx.c.accentSoft),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, Modifier.size(18.dp), tint = Avx.c.accent) }
            Spacer(Modifier.width(10.dp))
            Text(title, style = AvxType.num(19, FontWeight.Bold), color = Avx.c.ink, modifier = Modifier.weight(1f))
            action()
        }
        Spacer(Modifier.height(12.dp))
        SectionScope.content()
    }
}

/** Receiver for a section's content (lets it `return@Section` early). */
object SectionScope

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Avx.c.ink2)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun StatusLine(ok: Boolean, text: String, pending: Boolean = false, neutral: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        when {
            pending -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            neutral -> Icon(Icons.Filled.PhoneAndroid, null, Modifier.size(20.dp), tint = Avx.c.ink2)
            ok -> Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = Avx.c.good)
            else -> Icon(Icons.Filled.Warning, null, Modifier.size(20.dp), tint = Avx.c.warn)
        }
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun Hint(text: String) = Text(
    text, style = MaterialTheme.typography.bodySmall, color = Avx.c.ink2,
    modifier = Modifier.padding(top = 6.dp),
)

@Composable
private fun Divider() = Box(
    Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.surfaceVariant),
)

@Composable
private fun AppUpdate(prefs: Prefs) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember {
        // Shown once after the in-app updater replaced the app.
        val justUpdated = prefs.pendingUpdate.isNotEmpty() && prefs.pendingUpdate == Updater.installedVersion
        if (prefs.pendingUpdate.isNotEmpty()) prefs.pendingUpdate = ""
        mutableStateOf(if (justUpdated) "Updated to ${Updater.installedVersion}." else "")
    }
    var release by remember { mutableStateOf<Updater.Release?>(null) }
    var busy by remember { mutableStateOf(false) }
    var needsPermission by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        release = runCatching { Updater.latest(prefs) }.getOrNull()
        prefs.lastUpdateCheck = System.currentTimeMillis()
    }
    Text("ZevoSync ${Updater.installedVersion}", style = MaterialTheme.typography.bodyLarge)
    if (!BuildConfig.SELF_UPDATE) {
        Hint("Updates come from Google Play.")
        return
    }
    val r = release
    if (Updater.isNewer(r) && r != null) {
        Spacer(Modifier.height(8.dp))
        Text("Version ${r.version} is available", color = Avx.c.good, style = MaterialTheme.typography.titleSmall)
        if (r.notes.isNotBlank()) Hint(r.notes.take(400))
        Spacer(Modifier.height(8.dp))
        Button(shape = AvxButtonShape, enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    Updater.install(context, prefs, r) { status = it }
                    needsPermission = false
                } catch (e: Updater.NeedsInstallPermission) {
                    needsPermission = true
                    status = e.message ?: ""
                    prefs.pendingUpdate = ""
                } catch (e: Exception) {
                    status = "Update failed: ${e.message ?: "—"}"
                    prefs.pendingUpdate = ""
                }
                busy = false
            }
        }) { Text("Update to ${r.version}") }
    } else {
        Spacer(Modifier.height(8.dp))
        OutlinedButton(shape = AvxButtonShape, enabled = !busy, onClick = {
            busy = true
            scope.launch {
                status = try {
                    val got = Updater.latest(prefs, force = true)
                    release = got
                    prefs.lastUpdateCheck = System.currentTimeMillis()
                    if (Updater.isNewer(got)) "" else "Up to date."
                } catch (e: Exception) {
                    e.message ?: "Could not check for updates."
                }
                busy = false
            }
        }) { Text("Check for updates") }
    }
    if (status.isNotEmpty()) Hint(status)
    if (needsPermission) {
        Spacer(Modifier.height(8.dp))
        OutlinedButton(shape = AvxButtonShape, onClick = { context.startActivity(Updater.installPermissionIntent(context)) }) {
            Text("Allow updates")
        }
    }
}

/** Bluetooth tests: read the bike's ride list, or download the two newest rides (nothing is uploaded). */
@Composable
private fun Diagnostics() {
    val context = LocalContext.current
    var shareOpen by rememberSaveable { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    if (infoOpen) DiagnosticsInfo { infoOpen = false }
    Section(Icons.Filled.Build, "Diagnostics", action = {
        IconButton(onClick = { infoOpen = true }) { Icon(Icons.Outlined.Info, "About diagnostics", tint = Avx.c.ink2) }
    }) {
        Text("App log", style = MaterialTheme.typography.bodyLarge)
        Text("What the app did: connections, syncs and errors.", style = MaterialTheme.typography.bodySmall, color = Avx.c.ink2)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(shape = AvxButtonShape, onClick = { cleared = false; shareOpen = true }) { Text("Share log") }
            TextButton(onClick = { AppLog.clear(); cleared = true }) { Text("Clear log") }
        }
        if (cleared) Hint("Log cleared.")
        if (shareOpen) ShareLogDialog { shareOpen = false }
        Divider()
        ToggleRow("Show debug data", "Adds a Debug data page to the Bike tab, with the Bluetooth messages the bike sends.", BikeData.shown(context)) { BikeData.show(context, it) }
    }
}

/** What the log and the debug report hold, what they leave out, and when to share them. */
@Composable
private fun DiagnosticsInfo(onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text("About diagnostics") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            InfoPart(
                "App log", "A record of what the app did.",
                included = "App and Android version, phone model, number of rides, connections, sync results and errors.",
                leftOut = "Bike serial number, locations, dates, addresses, passwords and keys.",
                shareWhen = "A sync fails, the bike does not connect, or the app crashes.",
            )
            Divider()
            InfoPart(
                "Debug data", "The values in the bike's Bluetooth messages.",
                included = "Battery, range, ride and sensor values, app and Android version, and the bike model, if entered.",
                leftOut = "Bike serial number, locations and raw data.",
                shareWhen = "A value in the app is missing or looks wrong.",
            )
            Divider()
            Text("Neither is sent automatically. To send one to the developer, add it to an issue on ZevoSync's GitHub page. Issues are public.",
                fontSize = 13.sp, color = Avx.c.ink2)
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
)

@Composable
private fun InfoPart(title: String, what: String, included: String, leftOut: String, shareWhen: String) {
    Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Avx.c.ink)
    Text(what, fontSize = 13.sp, color = Avx.c.ink2)
    InfoLine("Included", included)
    InfoLine("Left out", leftOut, warn = true)
    InfoLine("Share it when", shareWhen)
}

/** [warn]: amber with an icon, so that what is left out stands out. */
@Composable
private fun InfoLine(name: String, text: String, warn: Boolean = false) {
    val c = Avx.c
    // The theme's amber is too pale for text on a light background.
    val amber = if (c.app.luminance() > 0.5f) Color(0xFF8A5A00) else c.warn
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (warn) Icon(Icons.Filled.VisibilityOff, null, Modifier.padding(end = 5.dp).size(15.dp), tint = amber)
        Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (warn) amber else c.accent)
    }
    Text(text, fontSize = 13.sp, fontWeight = if (warn) FontWeight.SemiBold else null, color = if (warn) amber else c.ink)
}

/** Puts [text] on the clipboard; [sensitive] keeps Android from showing it in the copy preview. */
private fun copyText(context: android.content.Context, label: String, text: String, sensitive: Boolean = false) {
    val clip = android.content.ClipData.newPlainText(label, text)
    if (sensitive) clip.description.extras = android.os.PersistableBundle().apply {
        putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
    context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
}
