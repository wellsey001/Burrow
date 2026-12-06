package com.wellsey.burrow.net

import android.content.Context
import android.media.MediaScannerConnection
import android.provider.DocumentsContract
import com.wellsey.burrow.data.Progress
import com.wellsey.burrow.work.Tasks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Network files copied or cut, waiting to be pasted on the phone or on another share. */
data class RemoteClip(val server: NetServer, val share: String, val entries: List<RemoteEntry>, val cut: Boolean)

/**
 * The network side of Burrow, shared by every screen, the background transfer runner and the
 * file picker provider: saved servers, one set of open connections, and the network clipboard.
 */
object Network {
    val smb = SmbBrowser()

    private var store: ServerStore? = null
    private val _servers = MutableStateFlow<List<NetServer>>(emptyList())
    val servers: StateFlow<List<NetServer>> = _servers.asStateFlow()

    private val _pins = MutableStateFlow<List<NetPin>>(emptyList())
    /** Server folders pinned to Home. */
    val pins: StateFlow<List<NetPin>> = _pins.asStateFlow()

    fun pin(context: Context, pin: NetPin) {
        init(context)
        if (_pins.value.any { it.key == pin.key }) return
        _pins.value = _pins.value + pin
        store?.savePins(_pins.value)
    }

    fun unpin(context: Context, key: String) {
        init(context)
        _pins.value = _pins.value.filterNot { it.key == key }
        store?.savePins(_pins.value)
    }

    fun renamePin(context: Context, key: String, label: String) {
        init(context)
        _pins.value = _pins.value.map { if (it.key == key) it.copy(label = label) else it }
        store?.savePins(_pins.value)
    }

    /** Network files waiting to be pasted. Burrow's ordinary clipboard holds phone files. */
    val clip = MutableStateFlow<RemoteClip?>(null)

    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        store = ServerStore(context.applicationContext).also {
            _servers.value = it.load()
            _pins.value = it.loadPins()
        }
    }

    fun server(context: Context, id: String): NetServer? {
        init(context)
        return _servers.value.firstOrNull { it.id == id }
    }

    fun save(context: Context, server: NetServer) {
        init(context)
        val list = _servers.value
        list.firstOrNull { it.id == server.id }?.let { smb.forget(it) }
        _servers.value = if (list.any { it.id == server.id }) list.map { if (it.id == server.id) server else it } else list + server
        store?.save(_servers.value)
        rootsChanged(context)
    }

    fun remove(context: Context, server: NetServer) {
        init(context)
        smb.forget(server)
        _servers.value = _servers.value.filterNot { it.id == server.id }
        store?.save(_servers.value)
        _pins.value = _pins.value.filterNot { it.serverId == server.id }
        store?.savePins(_pins.value)
        if (clip.value?.server?.id == server.id) clip.value = null
        rootsChanged(context)
    }

    /** Tells Android's file picker the list of servers changed. */
    private fun rootsChanged(context: Context) {
        context.contentResolver.notifyChange(DocumentsContract.buildRootsUri(ShareProvider.AUTHORITY), null)
    }

    /**
     * Pastes the network clipboard into [dest] (a phone folder or another share), in the
     * background with a progress notification. [onDone] runs once it has finished.
     */
    fun paste(context: Context, dest: Loc, onDone: () -> Unit = {}): Boolean {
        val c = clip.value ?: return false
        val lane = Tasks.network
        if (lane.busy) {
            lane.message("Wait for the current task to finish")
            return false
        }
        val title = if (c.cut) "Moving" else "Copying"
        val app = context.applicationContext
        lane.launch(app, title) {
            try {
                val made = smb.transfer(
                    sources = c.entries.map { Source.of(c.server, c.share, it) },
                    destDir = dest,
                    move = c.cut,
                    onProgress = { done, total, name -> lane.progress.value = Progress(title, done.coerceAtLeast(0), total.coerceAtLeast(0), name) },
                )
                if (c.cut) clip.value = null
                // New files on the phone should show up in the gallery and music apps
                val phone = made.filterIsInstance<Loc.Phone>().flatMap { l -> l.file.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toList() }
                if (phone.isNotEmpty()) MediaScannerConnection.scanFile(app, phone.toTypedArray(), null, null)
                val n = c.entries.size
                lane.message("${if (c.cut) "Moved" else "Copied"} $n item${if (n == 1) "" else "s"} to ${where(dest)}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lane.message(SmbBrowser.explain(e, c.server.host))
            } finally {
                lane.progress.value = null
                onDone()
            }
        }
        return true
    }

    fun where(l: Loc): String = when (l) {
        is Loc.Phone -> l.file.name.ifBlank { "this folder" }
        is Loc.Share -> if (l.path.isEmpty()) "${l.server.label} › ${l.share}" else l.name
    }
}
