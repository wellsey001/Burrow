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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wellsey.burrow.data.SortBy
import com.wellsey.burrow.data.ViewPrefs

/** The sort button and its menu, shared by phone folders and network folders. */
@Composable
fun SortMenuButton(prefs: ViewPrefs, chip: Boolean = false, onChange: ((ViewPrefs) -> ViewPrefs) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (chip) {
            // Shows the current order, e.g. "Name A–Z", so you can see it without opening the menu
            Surface(
                onClick = { open = true },
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.height(40.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Sort, "Sort", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(shortLabel(prefs), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        } else {
            IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
        }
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

/** "Name A–Z", "Date · newest", for the sort button. */
private fun shortLabel(p: ViewPrefs) = when (p.sortBy) {
    SortBy.Name -> if (p.descending) "Name Z–A" else "Name A–Z"
    SortBy.Type -> if (p.descending) "Type Z–A" else "Type A–Z"
    SortBy.Date -> if (p.descending) "Newest" else "Oldest"
    SortBy.Size -> if (p.descending) "Biggest" else "Smallest"
}

/** The two directions for each kind of sort, in plain words: [ascending, descending]. */
private fun orderLabels(s: SortBy) = when (s) {
    SortBy.Name, SortBy.Type -> listOf("A to Z", "Z to A")
    SortBy.Date -> listOf("Oldest first", "Newest first")
    SortBy.Size -> listOf("Smallest first", "Biggest first")
}
