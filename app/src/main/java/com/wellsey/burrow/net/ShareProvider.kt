package com.wellsey.burrow.net

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.MimeTypeMap
import com.wellsey.burrow.R
import kotlinx.coroutines.runBlocking
import java.io.FileNotFoundException

/**
 * Puts your network servers in Android's own file picker (the "Open" and "Save" screens every app
 * uses), so other apps can open, play and save files on Unraid without copying them first.
 *
 * Document IDs: "<server id>" is a server (its shares), "<server id>/<share>" the top of a share,
 * "<server id>/<share>/<path>" anything inside, with the path using backslashes.
 */
class ShareProvider : DocumentsProvider() {

    companion object {
        const val AUTHORITY = "com.wellsey.burrow.shares"

        private val ROOT_COLUMNS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_FLAGS, Root.COLUMN_ICON,
        )
        private val DOC_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
        )

        fun docId(server: NetServer, share: String? = null, path: String = ""): String = when {
            share == null -> server.id
            path.isEmpty() -> "${server.id}/$share"
            else -> "${server.id}/$share/$path"
        }

        /** A link other apps can read (and seek in) for a file on a server. */
        fun uriFor(server: NetServer, share: String, path: String): Uri =
            DocumentsContract.buildDocumentUri(AUTHORITY, docId(server, share, path))

        private val EXTRA_TYPES = mapOf(
            "mkv" to "video/x-matroska", "m4v" to "video/x-m4v", "ts" to "video/mp2t", "webm" to "video/webm",
            "avi" to "video/x-msvideo", "mov" to "video/quicktime", "flac" to "audio/flac", "opus" to "audio/opus",
            "m4a" to "audio/mp4", "ogg" to "audio/ogg", "wav" to "audio/wav",
        )

        fun mimeOf(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return "application/octet-stream"
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: EXTRA_TYPES[ext]
                ?: "application/octet-stream"
        }
    }

    /** A parsed document ID. */
    private data class Doc(val server: NetServer, val share: String?, val path: String) {
        val name: String
            get() = when {
                share == null -> server.label
                path.isEmpty() -> share
                else -> path.substringAfterLast('\\')
            }
    }

    private fun parse(id: String): Doc {
        val parts = id.split('/', limit = 3)
        val server = Network.server(context!!, parts[0]) ?: throw FileNotFoundException("That server has been removed from Burrow")
        return Doc(server, parts.getOrNull(1), parts.getOrNull(2) ?: "")
    }

    private fun idOf(d: Doc) = docId(d.server, d.share, d.path)

    override fun onCreate(): Boolean = true

    // ---------------------------------------------------------------- listing

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: ROOT_COLUMNS)
        Network.init(context!!)
        for (s in Network.servers.value) {
            c.newRow()
                .add(Root.COLUMN_ROOT_ID, s.id)
                .add(Root.COLUMN_TITLE, s.label)
                .add(Root.COLUMN_SUMMARY, if (s.name.isNotBlank() && s.name != s.host) s.host else "Network server")
                .add(Root.COLUMN_DOCUMENT_ID, s.id)
                .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD)
                .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
        }
        c.setNotificationUri(context!!.contentResolver, DocumentsContract.buildRootsUri(AUTHORITY))
        return c
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        val d = parse(documentId)
        when {
            d.share == null -> addDir(c, documentId, d.name, 0, creatable = false, changeable = false)
            d.path.isEmpty() -> addDir(c, documentId, d.name, 0, creatable = true, changeable = false)
            else -> {
                val e = blocking { Network.smb.stat(d.server, d.share, d.path) }
                    ?: throw FileNotFoundException("${d.name} isn't there any more")
                addEntry(c, d.server, d.share, e)
            }
        }
        return c
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        val d = parse(parentDocumentId)
        try {
            if (d.share == null) {
                blocking { Network.smb.shares(d.server) }.forEach { sh ->
                    addDir(c, docId(d.server, sh.name), sh.name, 0, creatable = true, changeable = false)
                }
            } else {
                blocking { Network.smb.list(d.server, d.share, d.path) }
                    .filter { !it.hidden }
                    .forEach { addEntry(c, d.server, d.share, it) }
            }
        } catch (e: FileNotFoundException) {
            throw e
        } catch (e: Exception) {
            // Shown by the file picker in place of the list
            c.extras = Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, SmbBrowser.explain(e, d.server.host)) }
        }
        c.setNotificationUri(context!!.contentResolver, DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentDocumentId))
        return c
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        if (documentId == parentDocumentId) return false
        val parts = parentDocumentId.split('/', limit = 3)
        val sep = if (parts.size >= 3) "\\" else "/"
        return documentId.startsWith(parentDocumentId + sep)
    }

    private fun addDir(c: MatrixCursor, id: String, name: String, modified: Long, creatable: Boolean, changeable: Boolean) {
        var flags = 0
        if (creatable) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        if (changeable) flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        c.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, name)
            .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
            .add(Document.COLUMN_SIZE, null)
            .add(Document.COLUMN_LAST_MODIFIED, if (modified > 0) modified else null)
            .add(Document.COLUMN_FLAGS, flags)
    }

    private fun addEntry(c: MatrixCursor, server: NetServer, share: String, e: RemoteEntry) {
        val id = docId(server, share, e.path)
        if (e.isDir) {
            addDir(c, id, e.name, e.lastModified, creatable = true, changeable = true)
            return
        }
        c.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, e.name)
            .add(Document.COLUMN_MIME_TYPE, mimeOf(e.name))
            .add(Document.COLUMN_SIZE, e.size)
            .add(Document.COLUMN_LAST_MODIFIED, e.lastModified)
            .add(
                Document.COLUMN_FLAGS,
                Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME,
            )
    }

    // ---------------------------------------------------------------- changes

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val d = parse(parentDocumentId)
        val share = d.share ?: throw FileNotFoundException("Pick a share to save into")
        val clean = displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Untitled" }
        val name = blocking { freeName(d.server, share, d.path, clean) }
        val path = SmbBrowser.join(d.path, name)
        blocking {
            if (mimeType == Document.MIME_TYPE_DIR) Network.smb.mkdir(d.server, share, path)
            else Network.smb.createFile(d.server, share, path)
        }
        changed(parentDocumentId)
        return docId(d.server, share, path)
    }

    private suspend fun freeName(s: NetServer, share: String, dir: String, name: String): String {
        if (!Network.smb.exists(s, share, SmbBrowser.join(dir, name))) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (Network.smb.exists(s, share, SmbBrowser.join(dir, "$base ($i)$ext"))) i++
        return "$base ($i)$ext"
    }

    override fun deleteDocument(documentId: String) {
        val d = parse(documentId)
        val share = d.share
        if (share == null || d.path.isEmpty()) throw UnsupportedOperationException("Servers and shares can't be deleted here")
        blocking {
            val e = Network.smb.stat(d.server, share, d.path) ?: return@blocking
            Network.smb.delete(d.server, share, e)
        }
        changed(parentId(documentId))
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val d = parse(documentId)
        val share = d.share
        if (share == null || d.path.isEmpty()) throw UnsupportedOperationException("Servers and shares can't be renamed here")
        val e = blocking { Network.smb.stat(d.server, share, d.path) } ?: throw FileNotFoundException(d.name)
        blocking { Network.smb.rename(d.server, share, e, displayName) }
        changed(parentId(documentId))
        return docId(d.server, share, SmbBrowser.join(SmbBrowser.parent(d.path), displayName))
    }

    private fun parentId(id: String): String {
        val parts = id.split('/', limit = 3)
        return when {
            parts.size < 3 -> parts[0]
            '\\' in parts[2] -> id.substringBeforeLast('\\')
            else -> "${parts[0]}/${parts[1]}"
        }
    }

    private fun changed(parentId: String) {
        context?.contentResolver?.notifyChange(DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentId), null)
    }

    // ---------------------------------------------------------------- reading and writing

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val d = parse(documentId)
        val share = d.share
        if (share == null || d.path.isEmpty()) throw FileNotFoundException("That's a folder")
        val flags = ParcelFileDescriptor.parseMode(mode)
        val write = mode.contains('w')
        // Plain "w" means start the file again, as Android's own providers treat it
        val truncate = mode.contains('t') || mode == "w"
        val open = { trunc: Boolean ->
            blocking { Network.smb.openRandom(d.server, share, d.path, write, trunc) }
        }
        val file = try {
            open(truncate)
        } catch (e: Exception) {
            throw FileNotFoundException(SmbBrowser.explain(e, d.server.host))
        }
        val size = if (truncate) 0L else file.fileInformation.standardInformation.endOfFile
        val thread = HandlerThread("burrow-share-io").apply { start() }
        val storage = context!!.getSystemService(StorageManager::class.java)
        val callback = SmbFileCallback(file, size, thread, reopen = { open(false) }, forget = { Network.smb.forget(d.server) })
        val pfd = storage.openProxyFileDescriptor(flags, callback, android.os.Handler(thread.looper))
        if (write) changed(parentId(documentId))
        return pfd
    }

    private fun <T> blocking(block: suspend () -> T): T = runBlocking { block() }
}

/**
 * Serves reads (and writes) for another app straight from the server. Reads come through a
 * 2 MB look-ahead buffer, because players ask for small pieces at a time. If the connection
 * drops, it reconnects once and carries on.
 */
private class SmbFileCallback(
    private var file: com.hierynomus.smbj.share.File,
    private var size: Long,
    private val thread: HandlerThread,
    private val reopen: () -> com.hierynomus.smbj.share.File,
    private val forget: () -> Unit,
) : ProxyFileDescriptorCallback() {

    private val cache = ByteArray(2 shl 20)
    private var cacheStart = 0L
    private var cacheLen = 0

    override fun onGetSize(): Long = size

    override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
        var done = 0
        while (done < size) {
            val pos = offset + done
            if (pos >= this.size) break
            if (pos < cacheStart || pos >= cacheStart + cacheLen) fill(pos)
            if (cacheLen <= 0 || pos >= cacheStart + cacheLen) break
            val from = (pos - cacheStart).toInt()
            val n = minOf(size - done, cacheLen - from)
            System.arraycopy(cache, from, data, done, n)
            done += n
        }
        return done
    }

    private fun fill(pos: Long) {
        cacheStart = pos
        cacheLen = 0
        retryOnce {
            cacheLen = 0
            while (cacheLen < cache.size) {
                val n = file.read(cache, pos + cacheLen, cacheLen, cache.size - cacheLen)
                if (n <= 0) break
                cacheLen += n
            }
        }
    }

    override fun onWrite(offset: Long, size: Int, data: ByteArray): Int {
        cacheLen = 0 // what we'd read ahead may now be out of date
        retryOnce { file.write(data, offset, 0, size) }
        if (offset + size > this.size) this.size = offset + size
        return size
    }

    override fun onFsync() {}

    override fun onRelease() {
        runCatching { file.close() }
        thread.quitSafely()
    }

    private fun retryOnce(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            try {
                forget()
                runCatching { file.close() }
                file = reopen()
                block()
            } catch (e2: Exception) {
                throw ErrnoException("smb", OsConstants.EIO)
            }
        }
    }
}
