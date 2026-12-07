package com.wellsey.burrow.ui

import android.app.Application
import android.media.MediaScannerConnection
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wellsey.burrow.data.FileEntry
import com.wellsey.burrow.data.Progress
import android.net.Uri
import com.wellsey.burrow.net.Loc
import com.wellsey.burrow.net.NetServer
import com.wellsey.burrow.net.Network
import com.wellsey.burrow.net.RemoteClip
import com.wellsey.burrow.net.RemoteEntry
import com.wellsey.burrow.net.ShareProvider
import com.wellsey.burrow.net.SmbBrowser
import com.wellsey.burrow.net.Source
import com.wellsey.burrow.net.Space
import com.wellsey.burrow.ui.FilesViewModel.Companion.plural
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File

/** Where you are on a server: its list of shares ([share] null), or a folder inside a share. */
data class NetLocation(val server: NetServer, val share: String?, val path: String = "")

/** Saved network servers and browsing their shared folders. */
class NetworkViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        private const val LIST_TIMEOUT_MS = 25_000L
    }

    init {
        Network.init(app)
    }

    // One set of connections, shared with background transfers and the file picker
    private val smb = Network.smb
    val servers: StateFlow<List<NetServer>> = Network.servers

    /** Network files copied or cut, waiting to be pasted. */
    val clip: StateFlow<RemoteClip?> = Network.clip.asStateFlow()

    private val _location = MutableStateFlow<NetLocation?>(null)
    val location: StateFlow<NetLocation?> = _location.asStateFlow()

    private val _entries = MutableStateFlow<List<RemoteEntry>>(emptyList())
    val entries: StateFlow<List<RemoteEntry>> = _entries.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // Shared with the background runner, so a job keeps going (and keeps showing) after this screen closes
    private val lane = com.wellsey.burrow.work.Tasks.network
    private val _progress = lane.progress
    val progress: StateFlow<Progress?> = _progress.asStateFlow()
    private var loadJob: Job? = null

    private val _messages = lane.messages
    val messages: SharedFlow<String> = _messages

    fun say(text: String) = message(text)

    private fun message(text: String) {
        lane.message(text)
    }

    // ---------------------------------------------------------------- saved servers

    fun saveServer(server: NetServer) {
        Network.save(getApplication(), server)
        _location.value?.let { if (it.server.id == server.id) _location.value = it.copy(server = server) }
    }

    fun removeServer(server: NetServer) {
        Network.remove(getApplication(), server)
    }

    // ---------------------------------------------------------------- browsing

    fun openServer(server: NetServer) {
        if (_location.value?.server?.id != server.id) {
            _entries.value = emptyList()
            _spaces.value = emptyMap()
        }
        go(NetLocation(server, null))
    }

    fun go(location: NetLocation) {
        // Never show the last folder's files under the new folder's name while it loads
        if (location != _location.value) {
            _entries.value = emptyList()
            _error.value = null
        }
        _location.value = location
        reload()
    }

    fun open(entry: RemoteEntry) {
        val loc = _location.value ?: return
        go(if (loc.share == null) loc.copy(share = entry.name, path = "") else loc.copy(path = entry.path))
    }

    /** Goes up one level. Returns false when already at the server's list of shares. */
    fun up(): Boolean {
        val loc = _location.value ?: return false
        when {
            loc.share == null -> return false
            loc.path.isEmpty() -> go(loc.copy(share = null))
            else -> go(loc.copy(path = SmbBrowser.parent(loc.path)))
        }
        return true
    }

    fun reload() {
        val loc = _location.value ?: return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                // A server that stops answering must not freeze the screen: give up after a while,
                // say so, and drop the connection so "Try again" starts fresh.
                val result = withTimeoutOrNull(LIST_TIMEOUT_MS) {
                    runInterruptible(Dispatchers.IO) {
                        runBlocking {
                            if (loc.share == null) smb.shares(loc.server) else smb.list(loc.server, loc.share, loc.path)
                        }
                    }
                }
                if (_location.value != loc) return@launch // you've moved on; this list is for elsewhere
                if (result == null) {
                    _entries.value = emptyList()
                    _error.value = "${loc.server.label} isn't answering. Check it's on and you're on the same Wi-Fi, then try again."
                    withContext(Dispatchers.IO) { smb.forget(loc.server) }
                } else {
                    _entries.value = result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_location.value == loc) {
                    _entries.value = emptyList()
                    _error.value = SmbBrowser.explain(e, loc.server.host)
                }
            } finally {
                if (_location.value == loc) _loading.value = false
            }
            loadSpace(loc)
        }
    }

    private val _spaces = MutableStateFlow<Map<String, Space>>(emptyMap())
    /** Free and total space per share name, on the server you're looking at. */
    val spaces: StateFlow<Map<String, Space>> = _spaces.asStateFlow()

    private suspend fun loadSpace(loc: NetLocation) {
        val shares = if (loc.share == null) _entries.value.map { it.name } else listOf(loc.share)
        for (sh in shares) {
            val sp = runCatching { smb.space(loc.server, sh) }.getOrNull() ?: continue
            _spaces.value = _spaces.value + (sh to sp)
        }
    }

    // ---------------------------------------------------------------- files

    /**
     * Opens a file in another app. Video and music play straight from the server ([onStream] gets
     * a link players can read and skip around in); anything else is copied to the phone first and
     * handed to [onReady], which works with every app.
     */
    fun openFile(entry: RemoteEntry, onReady: (File) -> Unit, onStream: (Uri, String, String) -> Unit) {
        val loc = _location.value ?: return
        val share = loc.share ?: return
        val mime = ShareProvider.mimeOf(entry.name)
        if (mime.startsWith("video/") || mime.startsWith("audio/")) {
            onStream(ShareProvider.uriFor(loc.server, share, entry.path), mime, entry.name)
            return
        }
        val dir = File(getApplication<Application>().cacheDir, "network")
        runOp("Opening") {
            withContext(Dispatchers.IO) {
                // Tidy up files opened more than a day ago.
                val dayAgo = System.currentTimeMillis() - 24L * 3600 * 1000
                dir.listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.deleteRecursively() }
            }
            val folder = File(dir, System.currentTimeMillis().toString())
            val files = smb.download(loc.server, share, listOf(entry), folder) { done, total, name ->
                _progress.value = Progress("Opening", done, total, name)
            }
            files.firstOrNull()?.let(onReady)
        }
    }

    /** Saves copies in Download/<server name> on the phone. */
    fun download(entries: List<RemoteEntry>) {
        val loc = _location.value ?: return
        val share = loc.share ?: return
        val folderName = loc.server.label.replace(Regex("[/\\\\:*?\"<>|]"), "_")
        val dest = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), folderName)
        runOp("Downloading") {
            val made = smb.download(loc.server, share, entries, dest) { done, total, name ->
                _progress.value = Progress("Downloading", done, total, name)
            }
            val paths = made.flatMap { f -> f.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toList() }
            MediaScannerConnection.scanFile(getApplication(), paths.toTypedArray(), null, null)
            message("Saved ${plural(made.size, "item")} to Download/$folderName")
        }
    }

    /** Sends files from the phone into the folder you're in. [move] deletes the originals afterwards. */
    fun upload(files: List<FileEntry>, move: Boolean, onDone: () -> Unit) {
        val loc = _location.value ?: return
        val share = loc.share ?: run { message("Open a share first"); return }
        val title = if (move) "Moving" else "Uploading"
        runOp(title) {
            smb.transfer(
                sources = files.map { Source.of(it.file) },
                destDir = Loc.Share(loc.server, share, loc.path),
                move = move,
                onProgress = { done, total, name -> _progress.value = Progress(title, done, total, name) },
            )
            if (move) {
                MediaScannerConnection.scanFile(getApplication(), files.map { it.file.absolutePath }.toTypedArray(), null, null)
            }
            onDone()
            message("${if (move) "Moved" else "Uploaded"} ${plural(files.size, "item")} to ${loc.server.label}")
        }
    }

    /** Puts network files on the network clipboard, to paste on the phone or another share. */
    fun copy(entries: List<RemoteEntry>, cut: Boolean) {
        val loc = _location.value ?: return
        val share = loc.share ?: return
        Network.clip.value = RemoteClip(loc.server, share, entries, cut)
        message("${plural(entries.size, "item")} ready to ${if (cut) "move" else "paste"}. Open a folder and tap Paste.")
    }

    fun clearClip() {
        Network.clip.value = null
    }

    /** Pastes the network clipboard into the folder you're in. */
    fun pasteHere() {
        val loc = _location.value ?: return
        val share = loc.share ?: run { message("Open a share first"); return }
        Network.paste(getApplication(), Loc.Share(loc.server, share, loc.path)) { reload() }
    }

    fun delete(entries: List<RemoteEntry>) {
        val loc = _location.value ?: return
        val share = loc.share ?: return
        runOp("Deleting") {
            _progress.value = Progress("Deleting", 0, 0, plural(entries.size, "item"))
            entries.forEach { e ->
                smb.delete(loc.server, share, e)
                // Take it off the list straight away rather than waiting for a refresh
                if (_location.value == loc) _entries.value = _entries.value.filterNot { it.path == e.path }
            }
            message("Deleted ${plural(entries.size, "item")}")
        }
    }

    fun rename(entry: RemoteEntry, newName: String) {
        val loc = _location.value ?: return
        val share = loc.share ?: return
        simple { smb.rename(loc.server, share, entry, newName); message("Renamed to $newName") }
    }

    fun createFolder(name: String) {
        val loc = _location.value ?: return
        val share = loc.share ?: return
        simple {
            val path = SmbBrowser.join(loc.path, name)
            smb.mkdir(loc.server, share, path)
            go(loc.copy(path = path))
        }
    }

    fun cancelOp() {
        lane.cancel()
        _progress.value = null
        message("Cancelled")
        reload()
    }

    /** A quick change with no progress bar. */
    private fun simple(block: suspend () -> Unit) {
        val host = _location.value?.server?.host ?: ""
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(SmbBrowser.explain(e, host))
            }
            reload()
        }
    }

    private fun runOp(title: String, block: suspend () -> Unit) {
        if (lane.busy) {
            message("Wait for the current task to finish")
            return
        }
        val host = _location.value?.server?.host ?: ""
        lane.launch(getApplication(), title) {
            _progress.value = Progress(title, 0, 0)
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(SmbBrowser.explain(e, host))
            } finally {
                _progress.value = null
                reload()
            }
        }
    }
}
