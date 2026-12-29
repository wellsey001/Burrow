package com.wellsey.burrow.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wellsey.burrow.data.Progress
import com.wellsey.burrow.ui.theme.SpaceGrotesk

/*
 * The building blocks of Burrow's "Bold and compact" look, shared by every screen so they
 * all line up: section headers, the big-title top bar, the filter/sort row, the bottom
 * action bar for selected files, and the floating progress and paste pills.
 */

/** Small uppercase label over a group: "STORAGE", "RECENT". */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 18.dp, bottom = 6.dp)
            .heightIn(min = 32.dp),
    ) {
        Text(
            title.uppercase(),
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            letterSpacing = 1.2.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        action?.invoke()
    }
}

/** The tinted colour used behind selection: a little of the accent over the page. */
@Composable
fun selectionTint(): Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f).compositeOver(MaterialTheme.colorScheme.surface)

/**
 * The top bar: the place's name big and bold, with where it is ([path]) small above it.
 * [onBack] adds a back arrow. Draws under the status bar itself.
 */
@Composable
fun BoldTopBar(
    title: String,
    path: String? = null,
    /** Where you are, as tappable steps ("Tower", "media"); shown in place of [path]. */
    trail: List<Pair<String, () -> Unit>>? = null,
    onBack: (() -> Unit)? = null,
    backLabel: String = "Back",
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = if (onBack != null) 4.dp else 16.dp, end = 4.dp, top = 8.dp, bottom = 2.dp)
            .heightIn(min = 56.dp),
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, backLabel) }
        }
        Column(Modifier.weight(1f)) {
            if (!trail.isNullOrEmpty()) {
                PathTrail(trail)
            } else if (!path.isNullOrBlank()) {
                Text(
                    path,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                title,
                style = if (path.isNullOrBlank() && trail.isNullOrEmpty()) MaterialTheme.typography.headlineLarge
                else MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** "Tower › media ›" in small type; tap a step to go there. Scrolls to the end when long. */
@Composable
fun PathTrail(steps: List<Pair<String, () -> Unit>>) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(steps.size) { if (steps.isNotEmpty()) state.scrollToItem(steps.lastIndex) }
    androidx.compose.foundation.lazy.LazyRow(state = state, verticalAlignment = Alignment.CenterVertically) {
        items(steps.size) { i ->
            val (label, go) = steps[i]
            Text(
                "$label ›",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier
                    .clip(MaterialTheme.shapes.extraSmall)
                    .clickable(onClick = go)
                    .padding(end = 4.dp, top = 2.dp, bottom = 2.dp),
            )
        }
    }
}

/** What an empty list says: an icon, a line, and optionally what to do about it. */
@Composable
fun EmptyState(icon: ImageVector, title: String, body: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.padding(32.dp),
    ) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.size(64.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
            }
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (body != null) {
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        action?.invoke()
    }
}

/** A rounded tile button in the tools row, e.g. the view toggle. */
@Composable
fun ToolSquare(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, label, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Type-to-filter, as a pill. [value] null = closed (tap to start typing). Matching is up to
 * the caller; this only edits the text.
 */
@Composable
fun FilterPill(value: String?, onChange: (String?) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = { if (value == null) onChange("") },
        shape = MaterialTheme.shapes.small,
        color = scheme.surfaceContainer,
        modifier = modifier.height(40.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
            Icon(
                Icons.Filled.FilterList,
                if (value == null) "Filter" else null,
                tint = if (value == null) scheme.onSurfaceVariant else scheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            if (value == null) {
                Text(hint, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f))
            } else {
                val focus = remember { FocusRequester() }
                val keyboard = LocalSoftwareKeyboardController.current
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(hint, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1)
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = { onChange(it) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus),
                    )
                }
                IconButton(onClick = { onChange(null) }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Close, "Close filter", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Filter, sort and anything else for a list, in one row under the title. */
@Composable
fun ToolsRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        content = content,
    )
}

/** One quiet line of facts under the tools: "14 items · 8.2 TB free". */
@Composable
fun InfoLine(text: String, modifier: Modifier = Modifier, warn: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
    )
}

/** The top of the screen while files are selected: count, clear, select all. */
@Composable
fun SelectionHeader(count: Int, onClear: () -> Unit, onSelectAll: (() -> Unit)?) {
    Surface(color = selectionTint()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
                .heightIn(min = 48.dp),
        ) {
            IconButton(onClick = onClear) { Icon(Icons.Filled.Close, "Clear selection") }
            Text("$count selected", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (onSelectAll != null) {
                Surface(
                    onClick = onSelectAll,
                    shape = MaterialTheme.shapes.small,
                    color = Color.Transparent,
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                ) {
                    Text(
                        "Select all",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** One button in the bottom action bar. */
data class BarAction(val label: String, val icon: ImageVector, val danger: Boolean = false, val onClick: () -> Unit)

/**
 * The actions for selected files, along the bottom where your thumb is. The first [shown]
 * get their own buttons; the rest go under "More".
 */
@Composable
fun ActionBar(actions: List<BarAction>, shown: Int = 4) {
    var more by remember { mutableStateOf(false) }
    val main = actions.take(if (actions.size <= shown + 1) actions.size else shown)
    val rest = actions.drop(main.size)
    Surface(color = selectionTint()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp),
        ) {
            main.forEach { a -> BarButton(a, Modifier.weight(1f)) }
            if (rest.isNotEmpty()) {
                Box(Modifier.weight(1f)) {
                    BarButton(BarAction("More", Icons.Filled.MoreHoriz) { more = true }, Modifier.fillMaxWidth())
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        rest.forEach { a ->
                            DropdownMenuItem(
                                text = { Text(a.label, color = if (a.danger) MaterialTheme.colorScheme.error else Color.Unspecified) },
                                leadingIcon = { Icon(a.icon, null) },
                                onClick = { more = false; a.onClick() },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarButton(a: BarAction, modifier: Modifier) {
    val color = if (a.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = a.onClick)
            .padding(vertical = 10.dp),
    ) {
        Icon(a.icon, null, tint = color, modifier = Modifier.size(22.dp))
        Text(a.label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}

/** A floating pill along the bottom: progress, things to paste. */
@Composable
fun Pill(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 56.dp)
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            content = content,
        )
    }
}

/** A task in progress (copying, uploading, zipping…) with a cancel button. */
@Composable
fun ProgressPill(progress: Progress, onCancel: () -> Unit) {
    Pill {
        Column(Modifier.weight(1f)) {
            val pct = if (progress.total > 0) " · ${(progress.fraction * 100).toInt()}%" else ""
            Text("${progress.title}…$pct", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (progress.detail.isNotBlank()) {
                Text(
                    progress.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            val track = MaterialTheme.colorScheme.outlineVariant
            if (progress.total > 0) {
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    strokeCap = StrokeCap.Round,
                    trackColor = track,
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                )
            } else {
                LinearProgressIndicator(strokeCap = StrokeCap.Round, trackColor = track, modifier = Modifier.fillMaxWidth().height(4.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        Surface(onClick = onCancel, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Cancel", modifier = Modifier.size(18.dp)) }
        }
    }
}

/** Things copied or cut, waiting to be pasted into the folder you're in. */
@Composable
fun PasteBar(text: String, onCancel: () -> Unit, onPaste: () -> Unit) {
    Pill {
        Icon(Icons.Filled.ContentPaste, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        )
        TextButton(onClick = onCancel) { Text("Cancel") }
        Button(onClick = onPaste) { Text("Paste here") }
    }
}

/** A small coloured label with a file's type: "MKV", "PDF". */
@Composable
fun TypeBadge(ext: String, tint: Color) {
    if (ext.isBlank()) return
    Text(
        ext.take(4).uppercase(),
        fontFamily = SpaceGrotesk,
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        letterSpacing = 0.6.sp,
        color = Color(0xFF0E1110),
        modifier = Modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .background(tint)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}
