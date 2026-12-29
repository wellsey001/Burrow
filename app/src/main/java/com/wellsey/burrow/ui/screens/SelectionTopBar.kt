package com.wellsey.burrow.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.wellsey.burrow.data.FileEntry
import com.wellsey.burrow.ui.FilesViewModel
import com.wellsey.burrow.ui.components.ActionBar
import com.wellsey.burrow.ui.components.BarAction
import com.wellsey.burrow.ui.components.ConfirmDeleteDialog
import com.wellsey.burrow.ui.components.SelectionHeader
import com.wellsey.burrow.ui.components.DetailsDialog
import com.wellsey.burrow.ui.components.NameDialog
import com.wellsey.burrow.util.openWith
import com.wellsey.burrow.util.shareFiles

/** The top of the screen while files are selected: how many, clear, select all. */
@Composable
fun SelectionTopBar(
    chosen: List<FileEntry>,
    allCount: Int,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
) {
    SelectionHeader(
        count = chosen.size,
        onClear = onClear,
        onSelectAll = if (chosen.size < allCount) onSelectAll else null,
    )
}

/**
 * What you can do with the selected files, along the bottom. [canPasteHere] is false on list
 * screens (search, categories, cleanup), where "Compress" has no folder to put the zip in.
 */
@Composable
fun SelectionActions(
    vm: FilesViewModel,
    chosen: List<FileEntry>,
    onClear: () -> Unit,
    canPasteHere: Boolean = true,
) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<FileEntry?>(null) }
    var zipping by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<FileEntry?>(null) }
    val single = chosen.singleOrNull()
    val pocket = remember(chosen) { com.wellsey.burrow.util.pocketLabel(context, chosen.map { it.file }) }

    val actions = buildList {
        add(BarAction("Copy", Icons.Filled.ContentCopy) { vm.copy(chosen); onClear() })
        add(BarAction("Move", Icons.Filled.ContentCut) { vm.cut(chosen); onClear() })
        if (chosen.none { it.isDir }) add(BarAction("Share", Icons.Filled.Share) { shareFiles(context, chosen.map { it.file }) })
        add(BarAction("Delete", Icons.Filled.Delete, danger = true) { confirmDelete = true })
        if (single != null) add(BarAction("Rename", Icons.Filled.DriveFileRenameOutline) { renaming = single })
        if (single != null && !single.isDir) add(BarAction("Open with…", Icons.Filled.OpenInNew) { openWith(context, single.file) })
        if (pocket != null) add(BarAction(pocket, Icons.Filled.Build) { com.wellsey.burrow.util.sendToPocketTool(context, chosen.map { it.file }) })
        if (canPasteHere) add(BarAction("Compress to zip", Icons.Filled.FolderZip) { zipping = true })
        if (single != null) add(BarAction("Details", Icons.Filled.Info) { details = single })
    }
    ActionBar(actions)

    if (confirmDelete) {
        ConfirmDeleteDialog(
            files = chosen,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                vm.delete(chosen)
                onClear()
            },
        )
    }
    renaming?.let { e ->
        NameDialog(
            title = "Rename",
            initial = e.name,
            confirmLabel = "Rename",
            selectBaseName = !e.isDir,
            onDismiss = { renaming = null },
            onConfirm = { name ->
                renaming = null
                if (name != e.name) vm.rename(e, name)
                onClear()
            },
        )
    }
    if (zipping) {
        NameDialog(
            title = "Compress to zip",
            initial = (single?.file?.nameWithoutExtension ?: "Archive"),
            confirmLabel = "Compress",
            onDismiss = { zipping = false },
            onConfirm = { name ->
                zipping = false
                vm.zip(chosen, name)
                onClear()
            },
        )
    }
    details?.let { e -> DetailsDialog(vm, e, onDismiss = { details = null }) }
}
