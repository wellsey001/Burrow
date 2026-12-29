package com.wellsey.burrow.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.burrow.data.FileEntry
import com.wellsey.burrow.net.Loc
import com.wellsey.burrow.net.Network
import com.wellsey.burrow.ui.FilesViewModel
import com.wellsey.burrow.ui.components.BoldTopBar
import com.wellsey.burrow.ui.components.EmptyState
import com.wellsey.burrow.ui.components.FileCell
import com.wellsey.burrow.ui.components.FileRow
import com.wellsey.burrow.ui.components.FilterPill
import com.wellsey.burrow.ui.components.InfoLine
import com.wellsey.burrow.ui.components.NameDialog
import com.wellsey.burrow.ui.components.PasteBar
import com.wellsey.burrow.ui.components.SortMenuButton
import com.wellsey.burrow.ui.components.ToolSquare
import com.wellsey.burrow.ui.components.ToolsRow
import com.wellsey.burrow.util.formatSize
import java.io.File

@Composable
fun BrowserScreen(
    vm: FilesViewModel,
    onOpenFile: (FileEntry) -> Unit,
    onSearch: () -> Unit,
    onLeave: () -> Unit,
) {
    val dir by vm.dir.collectAsStateWithLifecycle()
    val all by vm.entries.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val clip by vm.clip.collectAsStateWithLifecycle()
    val netClip by Network.clip.collectAsStateWithLifecycle()
    val volumes by vm.volumes.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var selected by remember { mutableStateOf(setOf<String>()) }
    var newFolder by rememberSaveable { mutableStateOf(false) }
    // Type-to-filter: null = closed; matches anywhere in the name, ignoring case
    var filter by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(dir) { selected = emptySet(); filter = null }

    val entries = remember(all, filter) {
        val q = filter?.trim().orEmpty()
        if (q.isEmpty()) all else all.filter { it.name.contains(q, ignoreCase = true) }
    }
    val root = remember(dir) { vm.repo.rootOf(dir) }
    val atRoot = dir.absolutePath == root.absolutePath
    val chosen = entries.filter { it.path in selected }
    val volume = volumes.firstOrNull { it.root.absolutePath == root.absolutePath }

    BackHandler {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            filter != null -> filter = null
            !vm.up() -> onLeave()
        }
    }

    val toggle: (FileEntry) -> Unit = { e ->
        selected = if (e.path in selected) selected - e.path else selected + e.path
    }
    val click: (FileEntry) -> Unit = { e ->
        when {
            selected.isNotEmpty() -> toggle(e)
            e.isDir -> vm.open(e.file)
            else -> onOpenFile(e)
        }
    }
    // Parent folders, as tappable steps above the title
    val trail = remember(dir, root, volumes) {
        val steps = mutableListOf<File>()
        var f: File? = dir.parentFile
        if (!atRoot) {
            while (f != null) {
                steps.add(0, f)
                if (f.absolutePath == root.absolutePath) break
                f = f.parentFile
            }
        }
        steps.map<File, Pair<String, () -> Unit>> { s ->
            (if (s.absolutePath == root.absolutePath) rootLabel(vm, root) else s.name) to { vm.open(s); Unit }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            if (selected.isNotEmpty()) {
                SelectionTopBar(
                    chosen = chosen,
                    allCount = entries.size,
                    onSelectAll = { selected = entries.map { it.path }.toSet() },
                    onClear = { selected = emptySet() },
                )
            } else {
                Column {
                    BoldTopBar(
                        title = if (atRoot) rootLabel(vm, root) else dir.name,
                        trail = trail,
                        onBack = if (atRoot) null else ({ vm.up(); Unit }),
                        backLabel = "Up",
                    ) {
                        IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, "Search") }
                    }
                    ToolsRow {
                        FilterPill(filter, { filter = it }, "Filter this folder", Modifier.weight(1f))
                        SortMenuButton(prefs, chip = true) { change -> vm.updatePrefs(change) }
                        ToolSquare(if (prefs.grid) Icons.Filled.ViewList else Icons.Filled.GridView, "Change view") {
                            vm.updatePrefs { it.copy(grid = !it.grid) }
                        }
                    }
                    InfoLine(
                        listOfNotNull(
                            FilesViewModel.plural(all.size, "item"),
                            volume?.let { "${formatSize(it.free)} free" },
                        ).joinToString(" · "),
                    )
                }
            }
        },
        floatingActionButton = {
            if (selected.isEmpty()) {
                FloatingActionButton(
                    onClick = { newFolder = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Icon(Icons.Filled.CreateNewFolder, "New folder")
                }
            }
        },
        bottomBar = {
            val nc = netClip
            val c = clip
            when {
                selected.isNotEmpty() -> SelectionActions(vm = vm, chosen = chosen, onClear = { selected = emptySet() })
                nc != null -> PasteBar(
                    text = "${FilesViewModel.plural(nc.entries.size, "item")} from ${nc.server.label} to ${if (nc.cut) "move" else "copy"}",
                    onCancel = { Network.clip.value = null },
                    onPaste = { Network.paste(context, Loc.Phone(dir)) { vm.reload() } },
                )
                c != null -> PasteBar(
                    text = "${FilesViewModel.plural(c.files.size, "item")} to ${if (c.cut) "move" else "copy"}",
                    onCancel = { vm.clearClip() },
                    onPaste = { vm.paste() },
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            when {
                loading && all.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                entries.isEmpty() && !filter.isNullOrBlank() -> EmptyState(
                    Icons.Filled.SearchOff,
                    "Nothing here matches \"${filter!!.trim()}\"",
                    modifier = Modifier.align(Alignment.Center),
                )
                entries.isEmpty() -> EmptyState(
                    Icons.Filled.FolderOpen,
                    "This folder is empty",
                    "Paste something here, or tap + to make a folder.",
                    modifier = Modifier.align(Alignment.Center),
                )
                prefs.grid -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 96.dp),
                ) {
                    items(entries, key = { it.path }) { e ->
                        FileCell(
                            entry = e,
                            selected = e.path in selected,
                            selectionMode = selected.isNotEmpty(),
                            onClick = { click(e) },
                            onLongClick = { toggle(e) },
                        )
                    }
                }
                else -> {
                    val listState = rememberLazyListState()
                    LaunchedEffect(dir) { listState.scrollToItem(0) }
                    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 96.dp)) {
                        items(entries, key = { it.path }) { e ->
                            FileRow(
                                entry = e,
                                selected = e.path in selected,
                                selectionMode = selected.isNotEmpty(),
                                onClick = { click(e) },
                                onLongClick = { toggle(e) },
                            )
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
            onConfirm = { newFolder = false; vm.createFolder(it) },
        )
    }
}

internal fun rootLabel(vm: FilesViewModel, root: File): String =
    vm.volumes.value.firstOrNull { it.root.absolutePath == root.absolutePath }?.name ?: "Internal storage"
