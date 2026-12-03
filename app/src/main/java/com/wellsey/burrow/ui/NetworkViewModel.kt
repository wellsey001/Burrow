package com.wellsey.burrow.ui

import android.app.Application
import android.media.MediaScannerConnection
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wellsey.burrow.data.FileEntry
import com.wellsey.burrow.data.Progress
import com.wellsey.burrow.net.NetServer
import com.wellsey.burrow.net.RemoteEntry
import com.wellsey.burrow.net.ServerStore
import com.wellsey.burrow.net.SmbBrowser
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
import kotlinx.coroutines.withContext
import java.io.File

/** Where you are on a server: its list of shares ([share] null), or a folder inside a share. */
data class NetLocation(val server: NetServer, val share: String?, val path: String = "")

/** Saved network servers and browsing their shared folders. */
class NetworkViewModel(app: Application) : AndroidViewModel(app) {

    private val store = ServerStore(app)
    private val smb = SmbBrowser()

    private val _servers = MutableStateFlow(store.load())
    val servers: StateFlow<List<NetServer>> = _servers.asStateFlow()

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

    private fun message(text: String) {
        lane.message(text)
    }

    // ---------------------------------------------------------------- saved servers

    fun saveServer(server: NetServer) {
        val list = _servers.value
        val old = list.firstOrNull { it.id == server.id }
        if (old != null) smb.forget(old)
        _servers.value = if (old != null) list.map { if (it.id == server.id) server else it } else list + server
        store.save(_servers.value)
        _location.value?.let { if (it.server.id == server.id) _location.value = it.copy(server = server) }
    }

    fun removeServer(server: NetServer) {
        smb.forget(server)
        _servers.value = _servers.value.filterNot { it.id == server.id }
        store.save(_servers.value)
    }

    // ---------------------------------------------------------------- browsing

    fun openServer(server: NetServer) {
        if (_location.value?.server?.id != server.id) _entries.value = emptyList()
        go(NetLocation(server, null))
    }

    fun go(location: NetLocation) {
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
                _entries.value = if (loc.share == null) {
                    smb.shares(loc.server)
                } else {
                    smb.list(loc.server, loc.share, loc.path)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _entries.value = emptyList()
                _error.value = SmbBrowser.explain(e, loc.server.host)
            } finally {
                _loading.value = false
            }
        }
    }

    // ---------------------------------------------------------------- files

    /** Copies a file to the phone so another app can open it, then hands it to [onReady]. */
    fun openFile(entry: RemoteEntry, onReady: (File) -> Unit) {
        val loc = _location.value ?: return
        val share = loc.share ?: return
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
            val sent = smb.upload(loc.server, share, files.map { it.file }, loc.path) { done, total, name ->
                _progress.value = Progress(title, done, total, name)
            }
            if (move) {
                withContext(Dispatchers.IO) { sent.forEach { it.deleteRecursively() } }
                MediaScannerConnection.scanFile(getApplication(), sent.map { it.absolutePath }.toTypedArray(), null, null)
            }
            onDone()
            message("${if (move) "Moved" else "Uploaded"} ${plural(sent.size, "item")} to ${loc.server.label}")
        }
    }

    fun delete(entries: List<RemoteEntry>) {
        val loc = _location.value ?: return
        val share = loc.share ?: return
        runOp("Deleting") {
            _progress.value = Progress("Deleting", 0, 0, plural(entries.size, "item"))
            entries.forEach { smb.delete(loc.server, share, it) }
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
