package com.wellsey.burrow.ui.screens

import android.os.Environment
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.burrow.data.Category
import com.wellsey.burrow.data.FileEntry
import com.wellsey.burrow.data.ListKind
import com.wellsey.burrow.data.StorageVolume
import com.wellsey.burrow.net.NetPin
import com.wellsey.burrow.net.NetServer
import com.wellsey.burrow.net.Network
import com.wellsey.burrow.ui.FilesViewModel
import com.wellsey.burrow.ui.NetworkViewModel
import com.wellsey.burrow.ui.components.FileRow
import com.wellsey.burrow.ui.components.SectionHeader
import com.wellsey.burrow.ui.components.ServerDialog
import com.wellsey.burrow.util.formatSize
import com.wellsey.burrow.util.typeStyle
import java.io.File

private data class Shortcut(val label: String, val icon: ImageVector, val dir: File)

/**
 * Home: storage at the top (the phone, cards, servers), then quick access (pinned server
 * folders and the usual phone folders), categories and recent files.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    vm: FilesViewModel,
    onOpenDir: (File) -> Unit,
    onOpenList: (ListKind) -> Unit,
    onOpenFile: (FileEntry) -> Unit,
    onSearch: () -> Unit,
    net: NetworkViewModel,
    onOpenServer: (NetServer) -> Unit,
    onOpenPin: (NetPin) -> Unit,
    onSettings: () -> Unit,
) {
    val pins by Network.pins.collectAsStateWithLifecycle()
    var unpinning by remember { mutableStateOf<NetPin?>(null) }
    val context = LocalContext.current
    val volumes by vm.volumes.collectAsStateWithLifecycle()
    val servers by net.servers.collectAsStateWithLifecycle()
    var addingServer by remember { mutableStateOf(false) }
    var editingServer by remember { mutableStateOf<NetServer?>(null) }
    var removingServer by remember { mutableStateOf<NetServer?>(null) }
    val stats by vm.stats.collectAsStateWithLifecycle()
    val scanCount by vm.scanCount.collectAsStateWithLifecycle()
    val lists by vm.lists.collectAsStateWithLifecycle()
    val recent = lists[ListKind.Recent]?.firstOrNull()?.files.orEmpty().take(5)
    val scan by vm.scan.collectAsStateWithLifecycle()
    LaunchedEffect(scan) { if (scan != null) vm.loadList(ListKind.Recent) }

    val root = vm.repo.internalRoot
    val shortcuts = listOf(
        Shortcut("Downloads", Icons.Filled.Download, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)),
        Shortcut("Camera", Icons.Filled.CameraAlt, File(root, "DCIM/Camera")),
        Shortcut("Pictures", Icons.Filled.Image, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)),
        Shortcut("Documents", Icons.Filled.Description, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)),
        Shortcut("Music", Icons.Filled.MusicNote, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)),
        Shortcut("Movies", Icons.Filled.Movie, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)),
    ).filter { it.dir.isDirectory }

    Scaffold(contentWindowInsets = WindowInsets(0.dp)) { padding ->
        LazyColumn(contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = 24.dp)) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                ) {
                    Text("Burrow", style = MaterialTheme.typography.displaySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.refreshVolumes(); vm.rescan() }) { Icon(Icons.Filled.Refresh, "Refresh") }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") }
                }
            }
            item {
                Surface(
                    onClick = onSearch,
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .height(48.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp)) {
                        Icon(Icons.Filled.Search, "Search", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Search your phone", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // ---- Storage: the phone and its cards, then servers, two to a row
            item {
                SectionHeader("Storage") {
                    TextButton(onClick = { addingServer = true }) {
                        Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Server")
                    }
                }
            }
            val cards = buildList<@Composable (Modifier) -> Unit> {
                volumes.forEachIndexed { i, v -> add { m -> VolumeCard(v, highlight = i == 0, onClick = { onOpenDir(v.root) }, modifier = m) } }
                servers.forEach { s ->
                    add { m ->
                        ServerCard(s, onClick = { onOpenServer(s) }, onEdit = { editingServer = s }, onRemove = { removingServer = s }, modifier = m)
                    }
                }
                if (servers.isEmpty()) add { m -> AddServerCard(onClick = { addingServer = true }, modifier = m) }
            }
            items(cards.chunked(2)) { pair ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    pair.forEach { card -> card(Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            // ---- Quick access: pinned server folders first, then phone folders
            if (pins.isNotEmpty() || shortcuts.isNotEmpty()) {
                item { SectionHeader("Quick access") }
                item {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    ) {
                        pins.forEach { pin ->
                            PinChip(
                                pin = pin,
                                serverName = servers.firstOrNull { it.id == pin.serverId }?.label ?: "",
                                onClick = { onOpenPin(pin) },
                                onLongClick = { unpinning = pin },
                            )
                        }
                        shortcuts.forEach { s -> FolderChip(s.label, s.icon) { onOpenDir(s.dir) } }
                    }
                }
            }

            // ---- Categories
            item {
                SectionHeader("Categories") {
                    val count = scanCount
                    if (count != null) {
                        Text(
                            "Scanning… ${"%,d".format(count)} files",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            items(Category.entries.chunked(3)) { row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    row.forEach { c ->
                        val kind = ListKind.entries.first { it.category == c }
                        val stat = stats[c]
                        val style = typeStyle(FileEntry("x.${sampleExt(c)}", "x.${sampleExt(c)}", false, 0, 0))
                        Surface(
                            onClick = { onOpenList(kind) },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Surface(shape = MaterialTheme.shapes.small, color = style.tint, modifier = Modifier.size(30.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(style.icon, null, tint = Color(0xFF0E1110), modifier = Modifier.size(18.dp))
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(c.label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                Text(
                                    if (stat == null) "…" else "${"%,d".format(stat.count)} · ${formatSize(stat.bytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // ---- Recent
            if (recent.isNotEmpty()) {
                item {
                    SectionHeader("Recent") {
                        TextButton(onClick = { onOpenList(ListKind.Recent) }) { Text("See all") }
                    }
                }
                items(recent, key = { "r:" + it.path }) { f ->
                    FileRow(
                        entry = f,
                        selected = false,
                        selectionMode = false,
                        showPath = true,
                        onClick = { onOpenFile(f) },
                        onLongClick = { onOpenFile(f) },
                    )
                }
            }
        }
    }

    unpinning?.let { pin ->
        AlertDialog(
            onDismissRequest = { unpinning = null },
            title = { Text("Unpin \"${pin.label}\"?") },
            text = { Text("It comes off Home. Nothing on the server changes.") },
            confirmButton = {
                TextButton(onClick = { unpinning = null; Network.unpin(context, pin.key) }) { Text("Unpin") }
            },
            dismissButton = { TextButton(onClick = { unpinning = null }) { Text("Cancel") } },
        )
    }

    if (addingServer) {
        ServerDialog(
            initial = null,
            onDismiss = { addingServer = false },
            onSave = { addingServer = false; net.saveServer(it); onOpenServer(it) },
        )
    }
    editingServer?.let { server ->
        ServerDialog(
            initial = server,
            onDismiss = { editingServer = null },
            onSave = { editingServer = null; net.saveServer(it) },
        )
    }
    removingServer?.let { server ->
        AlertDialog(
            onDismissRequest = { removingServer = null },
            title = { Text("Remove ${server.label}?") },
            text = { Text("This only removes it from Burrow. Nothing on the server is deleted.") },
            confirmButton = {
                TextButton(onClick = { removingServer = null; net.removeServer(server) }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removingServer = null }) { Text("Cancel") } },
        )
    }
}

/** A storage card: the phone (in the accent colour) or a memory card. */
@Composable
private fun VolumeCard(v: StorageVolume, highlight: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (highlight) scheme.primary else scheme.surfaceContainer
    val fg = if (highlight) scheme.onPrimary else scheme.onSurface
    val sub = if (highlight) scheme.onPrimary else scheme.onSurfaceVariant
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = bg, contentColor = fg, modifier = modifier.heightIn(min = 124.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (v.name == "Internal storage") Icons.Filled.Smartphone else Icons.Filled.SdStorage, null, modifier = Modifier.size(22.dp))
            Column {
                Text(
                    if (v.name == "Internal storage") "Phone" else v.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("${formatSize(v.free)} free of ${formatSize(v.total)}", style = MaterialTheme.typography.bodySmall, color = sub, maxLines = 1)
            }
            LinearProgressIndicator(
                progress = { if (v.total > 0) v.used.toFloat() / v.total else 0f },
                color = if (highlight) scheme.onPrimary else scheme.primary,
                trackColor = if (highlight) scheme.onPrimary.copy(alpha = 0.22f) else scheme.outlineVariant,
                strokeCap = StrokeCap.Round,
                modifier = Modifier.fillMaxWidth().height(5.dp),
            )
        }
    }
}

@Composable
private fun ServerCard(server: NetServer, onClick: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.heightIn(min = 124.dp)) {
        Box {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Dns, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Column {
                    Text(server.label, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (server.username.isBlank()) "${server.host} · guest" else server.host,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(Modifier.align(Alignment.TopEnd)) {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, "Server options", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; onRemove() })
                }
            }
        }
    }
}

@Composable
private fun AddServerCard(onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.heightIn(min = 124.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Text("Add a server", style = MaterialTheme.typography.titleMedium)
            Text("Unraid, a NAS or a PC", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinChip(pin: NetPin, serverName: String, onClick: () -> Unit, onLongClick: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .heightIn(min = 40.dp)
                .padding(horizontal = 12.dp),
        ) {
            Box(Modifier.size(8.dp).padding(0.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(8.dp)) {}
            }
            Spacer(Modifier.width(8.dp))
            Text(pin.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            if (serverName.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text(serverName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FolderChip(label: String, icon: ImageVector, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 40.dp)
                .padding(horizontal = 12.dp),
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

private fun sampleExt(c: Category) = when (c) {
    Category.Images -> "jpg"; Category.Videos -> "mp4"; Category.Audio -> "mp3"
    Category.Documents -> "docx"; Category.Archives -> "zip"; Category.Apks -> "apk"
}
