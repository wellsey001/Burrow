package com.wellsey.burrow.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wellsey.burrow.data.SortBy
import com.wellsey.burrow.data.ViewPrefs

/** The sort button and its menu, shared by phone folders and network folders. */
@Composable
fun SortMenuButton(prefs: ViewPrefs, onChange: ((ViewPrefs) -> ViewPrefs) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SortBy.entries.forEach { s ->
                DropdownMenuItem(
                    text = { Text(sortLabel(s)) },
                    leadingIcon = { RadioButton(selected = prefs.sortBy == s, onClick = null) },
                    onClick = {
                        // Picking date or size starts with the newest / biggest, which is what you usually want
                        onChange {
                            if (it.sortBy == s) it
                            else it.copy(sortBy = s, descending = s == SortBy.Date || s == SortBy.Size)
                        }
                    },
                )
            }
            HorizontalDivider()
            orderLabels(prefs.sortBy).forEachIndexed { i, label ->
                val descending = i == 1
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = { RadioButton(selected = prefs.descending == descending, onClick = null) },
                    onClick = { onChange { it.copy(descending = descending) } },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Folders first") },
                leadingIcon = { Checkbox(checked = prefs.foldersFirst, onCheckedChange = null) },
                onClick = { onChange { it.copy(foldersFirst = !it.foldersFirst) } },
            )
            DropdownMenuItem(
                text = { Text("Show hidden files") },
                leadingIcon = { Checkbox(checked = prefs.showHidden, onCheckedChange = null) },
                onClick = { onChange { it.copy(showHidden = !it.showHidden) } },
            )
        }
    }
}

private fun sortLabel(s: SortBy) = when (s) {
    SortBy.Name -> "Name"
    SortBy.Date -> "Date modified"
    SortBy.Size -> "Size"
    SortBy.Type -> "Type"
}

/** The two directions for each kind of sort, in plain words: [ascending, descending]. */
private fun orderLabels(s: SortBy) = when (s) {
    SortBy.Name, SortBy.Type -> listOf("A to Z", "Z to A")
    SortBy.Date -> listOf("Oldest first", "Newest first")
    SortBy.Size -> listOf("Smallest first", "Biggest first")
}
