package com.wellsey.burrow.ui.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wellsey.burrow.data.Progress
import com.wellsey.burrow.net.Loc
import com.wellsey.burrow.net.Network
import com.wellsey.burrow.net.SmbBrowser
import com.wellsey.burrow.net.Source
import com.wellsey.burrow.ui.theme.BurrowTheme
import com.wellsey.burrow.work.Tasks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Save to Burrow" in every app's Share menu: pick a folder on the phone or on a server and the
 * shared files (or text) are saved there. Saving to a server carries on in the background with
 * Burrow's usual progress notification.
 */
class SaveToActivity : ComponentActivity() {

    /** Something another app shared with us. */
    private sealed interface Incoming {
        data class Stream(val uri: Uri) : Incoming
        data class Text(val text: String, val subject: String?) : Incoming
    }

    private lateinit var incoming: List<Incoming>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Network.init(this)
        incoming = readIntent(intent)
        if (incoming.isEmpty()) {
            Toast.makeText(this, "Nothing to save", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        enableEdgeToEdge()
        setContent {
            BurrowTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    SaveScreen()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readIntent(i: Intent): List<Incoming> = when (i.action) {
        Intent.ACTION_SEND -> {
            val uri = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            val text = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            when {
                uri != null -> listOf(Incoming.Stream(uri))
                !text.isNullOrBlank() -> listOf(Incoming.Text(text, i.getStringExtra(Intent.EXTRA_SUBJECT)))
                else -> emptyList()
            }
        }
        Intent.ACTION_SEND_MULTIPLE ->
            i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty().map { Incoming.Stream(it) }
        else -> emptyList()
    }

    // ---------------------------------------------------------------- where you are in the picker

    /** null = the list of places; otherwise a folder on the phone or a server (share null = its shares). */
    private sealed interface Spot {
        data class Phone(val dir: File) : Spot
        data class Server(val serverId: String, val share: String?, val path: String) : Spot
    }

    private data class Place(val name: String, val icon: ImageVector, val spot: Spot, val detail: String? = null)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SaveScreen() {
        val prefs = remember { getSharedPreferences("save_to", Context.MODE_PRIVATE) }
        var spot by remember { mutableStateOf<Spot?>(null) }
        var rows by remember { mutableStateOf<List<Place>>(emptyList()) }
        var loading by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var progress by remember { mutableStateOf<Progress?>(null) }
        val last = remember { decode(prefs.getString("last", null)) }

        LaunchedEffect(spot) {
            error = null
            val s = spot
            if (s == null) {
                rows = places()
                return@LaunchedEffect
            }
            loading = true
            rows = emptyList()
            try {
                rows = withContext(Dispatchers.IO) { folders(s) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (s as? Spot.Server)?.let { sv -> SmbBrowser.explain(e, Network.server(this@SaveToActivity, sv.serverId)?.host ?: "") }
                    ?: (e.message ?: "Couldn't open that folder")
            } finally {
                loading = false
            }
        }

        fun up() {
            spot = when (val s = spot) {
                null -> { finish(); null }
                is Spot.Phone -> if (s.dir == Environment.getExternalStorageDirectory()) null else s.dir.parentFile?.let { Spot.Phone(it) }
                is Spot.Server -> when {
                    s.share == null -> null
                    s.path.isEmpty() -> s.copy(share = null)
                    else -> s.copy(path = SmbBrowser.parent(s.path))
                }
            }
        }
        BackHandler(enabled = progress == null) { up() }

        fun save(target: Spot) {
            prefs.edit().putString("last", encode(target)).apply()
            // The activity's own scope runs on the main thread, which the toasts and screen need
            lifecycleScope.launch {
                progress = Progress("Preparing", 0, 0)
                try {
                    saveTo(target) { p -> progress = p }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    progress = null
                    Toast.makeText(this@SaveToActivity, e.message ?: "Couldn't save", Toast.LENGTH_LONG).show()
                }
            }
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { if (spot == null) finish() else up() }) {
                            Icon(if (spot == null) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    },
                    title = {
                        Column {
                            Text(if (incoming.size == 1) "Save to…" else "Save ${incoming.size} items to…", maxLines = 1)
                            Text(
                                spot?.let { title(it) } ?: firstName(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                )
            },
            bottomBar = {
                val s = spot
                val canSave = s is Spot.Phone || (s is Spot.Server && s.share != null)
                if (canSave || progress != null) {
                    Surface(tonalElevation = 3.dp) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(16.dp),
                        ) {
                            val p = progress
                            if (p != null) {
                                Text("${p.title}… ${p.detail}", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Spacer(Modifier.size(8.dp))
                                if (p.total > 0) LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth())
                                else LinearProgressIndicator(Modifier.fillMaxWidth())
                            } else {
                                Button(onClick = { save(s!!) }, modifier = Modifier.fillMaxWidth()) { Text("Save here") }
                            }
                        }
                    }
                }
            },
        ) { padding ->
            Box(
                Modifier
                    .padding(padding)
                    .fillMaxSize()
            ) {
                when {
                    loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    error != null -> Text(
                        error!!,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(32.dp),
                    )
                    else -> LazyColumn {
                        if (spot == null && last != null && placeExists(last)) {
                            item {
                                Surface(
                                    onClick = { save(last) },
                                    enabled = progress == null,
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
                                        Icon(Icons.Filled.History, null)
                                        Spacer(Modifier.width(14.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text("Save to last place", style = MaterialTheme.typography.titleSmall)
                                            Text(title(last), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        if (spot != null && rows.isEmpty()) {
                            item {
                                Text(
                                    "No folders here. Tap Save here to save in this folder.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(24.dp),
                                )
                            }
                        }
                        items(rows) { r ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Start,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = progress == null) { spot = r.spot }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                            ) {
                                Icon(r.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(r.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    r.detail?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            HorizontalDivider(Modifier.padding(start = 60.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- places and folders

    private fun places(): List<Place> = buildList {
        val root = Environment.getExternalStorageDirectory()
        add(Place("Download", Icons.Filled.Download, Spot.Phone(File(root, Environment.DIRECTORY_DOWNLOADS)), "On this phone"))
        add(Place("Phone storage", Icons.Filled.PhoneAndroid, Spot.Phone(root), "All folders on this phone"))
        Network.servers.value.forEach { s -> add(Place(s.label, Icons.Filled.Dns, Spot.Server(s.id, null, ""), s.host)) }
        Network.pins.value.forEach { p ->
            val server = Network.servers.value.firstOrNull { it.id == p.serverId } ?: return@forEach
            add(Place(p.label, Icons.Filled.FolderShared, Spot.Server(p.serverId, p.share, p.path), "Pinned · ${server.label}"))
        }
    }

    private suspend fun folders(s: Spot): List<Place> = when (s) {
        is Spot.Phone -> s.dir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty()
            .sortedBy { it.name.lowercase() }
            .map { Place(it.name, Icons.Filled.Folder, Spot.Phone(it)) }
        is Spot.Server -> {
            val server = Network.server(this, s.serverId) ?: throw IllegalStateException("That server was removed")
            if (s.share == null) {
                Network.smb.shares(server).map { Place(it.name, Icons.Filled.FolderShared, s.copy(share = it.name, path = "")) }
            } else {
                Network.smb.list(server, s.share, s.path).filter { it.isDir && !it.hidden }
                    .sortedBy { it.name.lowercase() }
                    .map { Place(it.name, Icons.Filled.Folder, s.copy(path = it.path)) }
            }
        }
    }

    private fun title(s: Spot): String = when (s) {
        is Spot.Phone -> s.dir.path.removePrefix(Environment.getExternalStorageDirectory().path).trimStart('/').ifEmpty { "Phone storage" }
        is Spot.Server -> {
            val name = Network.servers.value.firstOrNull { it.id == s.serverId }?.label ?: "Server"
            listOfNotNull(name, s.share, s.path.ifEmpty { null }?.replace("\\", " › ")).joinToString(" › ")
        }
    }

    private fun placeExists(s: Spot) = when (s) {
        is Spot.Phone -> s.dir.isDirectory
        is Spot.Server -> s.share != null && Network.servers.value.any { it.id == s.serverId }
    }

    private fun encode(s: Spot): String = when (s) {
        is Spot.Phone -> "phone|${s.dir.path}"
        is Spot.Server -> "server|${s.serverId}|${s.share ?: ""}|${s.path}"
    }

    private fun decode(v: String?): Spot? {
        val p = v?.split('|') ?: return null
        return when (p.firstOrNull()) {
            "phone" -> Spot.Phone(File(p.getOrNull(1) ?: return null))
            "server" -> if (p.size >= 4 && p[2].isNotEmpty()) Spot.Server(p[1], p[2], p[3]) else null
            else -> null
        }
    }

    private fun firstName(): String = when (val f = incoming.first()) {
        is Incoming.Stream -> nameOf(f.uri) + if (incoming.size > 1) " and ${incoming.size - 1} more" else ""
        is Incoming.Text -> "Text"
    }

    // ---------------------------------------------------------------- saving

    private fun nameOf(uri: Uri): String {
        val fromProvider = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        val name = fromProvider ?: uri.lastPathSegment?.substringAfterLast('/')
        if (!name.isNullOrBlank() && name.contains('.')) return clean(name)
        val ext = contentResolver.getType(uri)?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val base = name?.takeIf { it.isNotBlank() } ?: "Shared ${stamp()}"
        return clean(if (ext != null) "$base.$ext" else base)
    }

    private fun clean(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120)

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.UK).format(Date())

    /**
     * Copies what was shared into [dir] (on the phone), never overwriting. Done while this screen
     * is open, because the permission to read another app's files ends when it closes.
     */
    private suspend fun stage(dir: File, onProgress: (Progress) -> Unit): List<File> = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val out = mutableListOf<File>()
        incoming.forEachIndexed { i, item ->
            val name = when (item) {
                is Incoming.Stream -> nameOf(item.uri)
                is Incoming.Text -> clean((item.subject ?: item.text.lineSequence().first()).take(40).trim().ifBlank { "Note" }) + ".txt"
            }
            val target = unique(dir, name)
            withContext(Dispatchers.Main) { onProgress(Progress("Saving", i.toLong(), incoming.size.toLong(), name)) }
            try {
                when (item) {
                    is Incoming.Stream -> (contentResolver.openInputStream(item.uri) ?: throw IllegalStateException("Couldn't read $name"))
                        .use { input -> FileOutputStream(target).use { input.copyTo(it, 1 shl 20) } }
                    is Incoming.Text -> target.writeText(item.text)
                }
            } catch (e: Exception) {
                target.delete()
                throw e
            }
            out += target
        }
        out
    }

    private fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) f = File(dir, "$base (${i++})$ext")
        return f
    }

    private suspend fun saveTo(target: Spot, onProgress: (Progress) -> Unit) {
        when (target) {
            is Spot.Phone -> {
                if (!Environment.isExternalStorageManager()) {
                    throw IllegalStateException("Open Burrow once and allow access to all files first")
                }
                val saved = stage(target.dir, onProgress)
                android.media.MediaScannerConnection.scanFile(this, saved.map { it.path }.toTypedArray(), null, null)
                Toast.makeText(this, "Saved ${plural(saved.size)} to ${title(target)}", Toast.LENGTH_SHORT).show()
                finish()
            }
            is Spot.Server -> {
                val server = Network.server(this, target.serverId) ?: throw IllegalStateException("That server was removed")
                val share = target.share ?: throw IllegalStateException("Pick a share first")
                val lane = Tasks.network
                if (lane.busy) throw IllegalStateException("Burrow is busy with another network transfer. Try again when it's done.")
                // Copy here first, then send in the background, so closing this screen doesn't stop it
                val staging = File(cacheDir, "share-in/${System.currentTimeMillis()}")
                val files = stage(staging, onProgress)
                val app = applicationContext
                val where = title(target)
                lane.launch(app, "Uploading") {
                    try {
                        Network.smb.transfer(
                            sources = files.map { Source.of(it) },
                            destDir = Loc.Share(server, share, target.path),
                            move = true,
                            onProgress = { done, total, name ->
                                lane.progress.value = Progress("Uploading", done.coerceAtLeast(0), total.coerceAtLeast(0), name)
                            },
                        )
                        lane.message("Saved ${plural(files.size)} to $where")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lane.message(SmbBrowser.explain(e, server.host))
                    } finally {
                        lane.progress.value = null
                        staging.deleteRecursively()
                    }
                }
                Toast.makeText(this, "Saving to $where…", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun plural(n: Int) = if (n == 1) "1 item" else "$n items"
}
