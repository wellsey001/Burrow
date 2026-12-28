package com.wellsey.burrow.ui.screens

import android.net.Uri
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Clear
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import com.wellsey.burrow.ui.components.SortMenuButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.burrow.data.FileEntry
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.ui.platform.LocalContext
import com.wellsey.burrow.net.NetPin
import com.wellsey.burrow.net.Network
import com.wellsey.burrow.net.RemoteEntry
import com.wellsey.burrow.net.RemoteThumb
import com.wellsey.burrow.net.Space
import com.wellsey.burrow.net.sizeText
import androidx.compose.material3.LinearProgressIndicator
import com.wellsey.burrow.net.SmbBrowser
import com.wellsey.burrow.ui.FilesViewModel
import com.wellsey.burrow.ui.NetLocation
import com.wellsey.burrow.ui.NetworkViewModel
import com.wellsey.burrow.ui.components.ConfirmDeleteDialog
import com.wellsey.burrow.ui.components.FileCell
import com.wellsey.burrow.ui.components.FileRow
import com.wellsey.burrow.ui.components.NameDialog
import com.wellsey.burrow.ui.components.ServerDialog
import java.io.File

/** Shows a remote entry with the same rows and icons as local files (no thumbnails). */
private fun RemoteEntry.asFileEntry() = FileEntry(path, name, isDir, size, lastModified)

/**
 * Browsing a network server: first its shares, then the folders inside one. Tap a file to
 * open it (it's copied to the phone first), long-press to select, download, rename or delete.
 * Files copied or cut in Burrow can be pasted here to upload them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen(
    vm: FilesViewModel,
    net: NetworkViewModel,
    onBack: () -> Unit,
    onOpenLocalFile: (File) -> Unit,
    onStream: (Uri, String, String) -> Unit,
) {
    val location by net.location.collectAsStateWithLifecycle()
    val loc = location ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val raw by net.entries.collectAsStateWithLifecycle()
    val loading by net.loading.collectAsStateWithLifecycle()
    val error by net.error.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val clip by vm.clip.collectAsStateWithLifecycle()
    val netClip by net.clip.collectAsStateWithLifecycle()
    val pins by Network.pins.collectAsStateWithLifecycle()
    val spaces by net.spaces.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val byPath = remember(raw) { raw.associateBy { it.path } }
    // Photos, videos and songs on the server get thumbnails, made once and kept on the phone
    val thumbOf: (FileEntry) -> Any? = { e ->
        loc.share?.let { sh -> RemoteThumb(loc.server.id, sh, e.path, e.lastModified, e.size) }
    }
    // Type-to-filter: null = closed; matches anywhere in the name, ignoring case
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val sorted = remember(raw, prefs) {
        vm.repo.sort(raw.filter { prefs.showHidden || !it.hidden }.map { it.asFileEntry() }, prefs)
    }
    val entries = remember(sorted, filter) {
        val q = filter?.trim().orEmpty()
        if (q.isEmpty()) sorted else sorted.filter { it.name.contains(q, ignoreCase = true) }
    }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var menu by remember { mutableStateOf(false) }
    var newFolder by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<RemoteEntry?>(null) }
    var deleting by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var shareByName by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(loc.share, loc.path) { selected = emptySet(); filter = null }

    val atShares = loc.share == null
    val chosen = selected.mapNotNull { byPath[it] }

    BackHandler {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            filter != null -> filter = null
            !net.up() -> onBack()
        }
    }

    val toggle: (FileEntry) -> Unit = { e ->
        if (!atShares) selected = if (e.path in selected) selected - e.path else selected + e.path
    }
    val click: (FileEntry) -> Unit = { e ->
        val r = byPath[e.path]
        when {
            r == null -> Unit
            selected.isNotEmpty() -> toggle(e)
            r.isDir -> net.open(r)
            else -> net.openFile(r, onOpenLocalFile, onStream)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            if (selected.isNotEmpty()) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "Clear selection") } },
                    title = { Text("${chosen.size} selected") },
                    actions = {
                        IconButton(onClick = { vm.clearClip(); net.copy(chosen, cut = false); selected = emptySet() }) {
                            Icon(Icons.Filled.ContentCopy, "Copy")
                        }
                        IconButton(onClick = { vm.clearClip(); net.copy(chosen, cut = true); selected = emptySet() }) {
                            Icon(Icons.Filled.ContentCut, "Cut")
                        }
                        IconButton(onClick = { deleting = chosen }) { Icon(Icons.Filled.Delete, "Delete") }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Select all") },
                                leadingIcon = { Icon(Icons.Filled.SelectAll, null) },
                                onClick = { menu = false; selected = entries.map { it.path }.toSet() },
                            )
                            DropdownMenuItem(
                                text = { Text("Download to phone") },
                                leadingIcon = { Icon(Icons.Filled.Download, null) },
                                onClick = { menu = false; net.download(chosen); selected = emptySet() },
                            )
                            chosen.singleOrNull()?.let { one ->
                                DropdownMenuItem(
                                    text = { Text("Rename") },
                                    leadingIcon = { Icon(Icons.Filled.DriveFileRenameOutline, null) },
                                    onClick = { menu = false; renaming = one },
                                )
                            }
                        }
                    },
                )
            } else {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { if (!net.up()) onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    },
                    title = {
                        val f = filter
                        if (f != null) {
                            FilterField(
                                value = f,
                                onChange = { filter = it },
                                hint = if (atShares) "Filter shares" else "Filter this folder",
                            )
                        } else {
                            Text(
                                when {
                                    atShares -> loc.server.label
                                    loc.path.isEmpty() -> loc.share!!
                                    else -> loc.path.substringAfterLast('\\')
                                },
                                maxLines = 1,
                            )
                        }
                    },
                    actions = {
                        if (filter == null) {
                            IconButton(onClick = { filter = "" }) { Icon(Icons.Filled.FilterList, "Filter") }
                        } else {
                            IconButton(onClick = { filter = null }) { Icon(Icons.Filled.Close, "Close filter") }
                        }
                        if (!atShares) {
                            SortMenuButton(prefs) { change -> vm.updatePrefs(change) }
                            IconButton(onClick = { vm.updatePrefs { it.copy(grid = !it.grid) } }) {
                                Icon(if (prefs.grid) Icons.Filled.ViewList else Icons.Filled.GridView, "Change view")
                            }
                        }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (loc.share != null) {
                                DropdownMenuItem(
                                    text = { Text("New folder") },
                                    leadingIcon = { Icon(Icons.Filled.CreateNewFolder, null) },
                                    onClick = { menu = false; newFolder = true },
                                )
                            }
                            loc.share?.let { sh ->
                                val key = NetPin(loc.server.id, sh, loc.path, "").key
                                val pinned = pins.any { it.key == key }
                                DropdownMenuItem(
                                    text = { Text(if (pinned) "Unpin from Home" else "Pin to Home") },
                                    leadingIcon = { Icon(Icons.Filled.PushPin, null) },
                                    onClick = {
                                        menu = false
                                        if (pinned) {
                                            Network.unpin(context, key)
                                        } else {
                                            val label = if (loc.path.isEmpty()) sh else loc.path.substringAfterLast('\\')
                                            Network.pin(context, NetPin(loc.server.id, sh, loc.path, label))
                                            net.say("Pinned \"$label\" to Home")
                                        }
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Edit server") },
                                onClick = { menu = false; editing = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Open a share by name") },
                                onClick = { menu = false; shareByName = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Refresh") },
                                leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                                onClick = { menu = false; net.reload() },
                            )
                            if (atShares) {
                                DropdownMenuItem(
                                    text = { Text(if (prefs.showHidden) "Hide hidden files" else "Show hidden files") },
                                    onClick = { menu = false; vm.updatePrefs { it.copy(showHidden = !it.showHidden) } },
                                )
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            if (!atShares && selected.isEmpty() && error == null) {
                FloatingActionButton(onClick = { newFolder = true }) {
                    Icon(Icons.Filled.CreateNewFolder, "New folder")
                }
            }
        },
        bottomBar = {
            val c = clip
            val nc = netClip
            if (nc != null && !atShares) {
                PasteBar(
                    text = "${FilesViewModel.plural(nc.entries.size, "item")} from ${nc.server.label} to ${if (nc.cut) "move" else "copy"}",
                    onCancel = { net.clearClip() },
                    onPaste = { net.pasteHere() },
                )
            } else if (c != null && !atShares) {
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, tonalElevation = 3.dp) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        Icon(Icons.Filled.ContentPaste, null)
                        Text(
                            "${FilesViewModel.plural(c.files.size, "item")} to ${if (c.cut) "move" else "upload"}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 12.dp),
                        )
                        TextButton(onClick = { vm.clearClip() }) { Text("Cancel") }
                        TextButton(onClick = { net.upload(c.files, c.cut) { vm.clearClip() } }) {
                            Text("Paste here", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            NetBreadcrumbs(loc, onGo = { net.go(it) })
            if (loading && entries.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            loc.share?.let { sh -> spaces[sh] }?.takeIf { it.total > 0 }?.let { sp ->
                Text(
                    "${sizeText(sp.free)} free on ${loc.share}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (sp.free < sp.total / 10) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            Box(Modifier.fillMaxSize()) {
                val err = error
                when {
                    loading && entries.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    err != null -> ErrorPanel(
                        message = err,
                        atShares = atShares,
                        onRetry = { net.reload() },
                        onEdit = { editing = true },
                        onShareByName = { shareByName = true },
                        modifier = Modifier.align(Alignment.Center),
                    )
                    entries.isEmpty() -> Text(
                        when {
                            !filter.isNullOrBlank() -> "Nothing here matches \"${filter!!.trim()}\""
                            atShares -> "No shared folders found"
                            else -> "This folder is empty"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    atShares -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(entries, key = { it.path }) { e -> ShareRow(e.name, spaces[e.name], onClick = { click(e) }) }
                    }
                    prefs.grid -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(96.dp),
                        contentPadding = PaddingValues(8.dp, 4.dp, 8.dp, 88.dp),
                    ) {
                        items(entries, key = { it.path }) { e ->
                            FileCell(
                                entry = e,
                                selected = e.path in selected,
                                selectionMode = selected.isNotEmpty(),
                                onClick = { click(e) },
                                onLongClick = { toggle(e) },
                                thumbModel = thumbOf(e),
                            )
                        }
                    }
                    else -> {
                        val listState = rememberLazyListState()
                        LaunchedEffect(loc.share, loc.path) { listState.scrollToItem(0) }
                        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 88.dp)) {
                            items(entries, key = { it.path }) { e ->
                                FileRow(
                                    entry = e,
                                    selected = e.path in selected,
                                    selectionMode = selected.isNotEmpty(),
                                    onClick = { click(e) },
                                    onLongClick = { toggle(e) },
                                    thumbModel = thumbOf(e),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (newFolder) {
        NameDialog(
            title = "New folder",
            initial = "",
            confirmLabel = "Create",
            onDismiss = { newFolder = false },
            onConfirm = { newFolder = false; net.createFolder(it) },
        )
    }
    renaming?.let { r ->
        NameDialog(
            title = "Rename",
            initial = r.name,
            confirmLabel = "Rename",
            selectBaseName = !r.isDir,
            onDismiss = { renaming = null },
            onConfirm = { renaming = null; selected = emptySet(); net.rename(r, it) },
        )
    }
    deleting?.let { list ->
        ConfirmDeleteDialog(
            files = list.map { it.asFileEntry() },
            onDismiss = { deleting = null },
            onConfirm = { deleting = null; selected = emptySet(); net.delete(list) },
        )
    }
    if (editing) {
        ServerDialog(
            initial = loc.server,
            onDismiss = { editing = false },
            onSave = { editing = false; net.saveServer(it); net.reload() },
        )
    }
    if (shareByName) {
        NameDialog(
            title = "Open a share",
            initial = "",
            confirmLabel = "Open",
            onDismiss = { shareByName = false },
            onConfirm = { shareByName = false; net.go(NetLocation(loc.server, it)) },
        )
    }
}

/** The search box that replaces the title while filtering. Opens with the keyboard up. */
@Composable
private fun FilterField(value: String, onChange: (String) -> Unit, hint: String) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    TextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(hint) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        trailingIcon = if (value.isNotEmpty()) {
            { IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Clear, "Clear") } }
        } else null,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus),
    )
}

@Composable
fun PasteBar(text: String, onCancel: () -> Unit, onPaste: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, tonalElevation = 3.dp) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Icon(Icons.Filled.ContentPaste, null)
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            )
            TextButton(onClick = onCancel) { Text("Cancel") }
            TextButton(onClick = onPaste) { Text("Paste here", fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun ShareRow(name: String, space: Space?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Icon(Icons.Filled.FolderShared, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (space != null && space.total > 0) {
                Text(
                    "${sizeText(space.free)} free of ${sizeText(space.total)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(
                    progress = { (1f - space.free.toFloat() / space.total).coerceIn(0f, 1f) },
                    color = if (space.free < space.total / 10) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 6.dp, end = 16.dp)
                        .fillMaxWidth()
                        .height(4.dp),
                )
            }
        }
        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ErrorPanel(
    message: String,
    atShares: Boolean,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onShareByName: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.padding(32.dp),
    ) {
        Icon(Icons.Filled.CloudOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
        Text(message, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onEdit) { Text("Edit server") }
            Button(onClick = onRetry) { Text("Try again") }
        }
        if (atShares) {
            TextButton(onClick = onShareByName) { Text("Open a share by name") }
        }
    }
}

/** "Tower › media › Films" — tap any part to jump there. */
@Composable
private fun NetBreadcrumbs(loc: NetLocation, onGo: (NetLocation) -> Unit) {
    val parts = remember(loc) {
        buildList {
            add(loc.server.label to NetLocation(loc.server, null))
            val share = loc.share ?: return@buildList
            add(share to NetLocation(loc.server, share, ""))
            var acc = ""
            loc.path.split('\\').filter { it.isNotEmpty() }.forEach { p ->
                acc = SmbBrowser.join(acc, p)
                add(p to NetLocation(loc.server, share, acc))
            }
        }
    }
    val state = rememberLazyListState()
    LaunchedEffect(parts.size) { if (parts.isNotEmpty()) state.scrollToItem(parts.lastIndex) }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        itemsIndexed(parts) { i, (label, target) ->
            val last = i == parts.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (last) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .clickable(enabled = !last) { onGo(target) }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                )
                if (!last) {
                    Icon(
                        Icons.Filled.ChevronRight, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
