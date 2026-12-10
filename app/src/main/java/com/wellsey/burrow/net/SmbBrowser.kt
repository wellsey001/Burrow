package com.wellsey.burrow.net

import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.session.Session
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.coroutines.coroutineContext

/** A file, folder or share on a network server. [path] is relative to the share, using "\". */
data class RemoteEntry(
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val lastModified: Long,
    val path: String,
    val hidden: Boolean = false,
)

/** An error whose message is already written for the user. */
class FriendlyException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Where a file or folder lives: on the phone, or in a share on a server. */
sealed interface Loc {
    val name: String
    fun child(name: String): Loc

    data class Phone(val file: File) : Loc {
        override val name: String get() = file.name
        override fun child(name: String): Loc = Phone(File(file, name))
    }

    /** [path] is relative to the share, using backslashes; "" is the top of the share. */
    data class Share(val server: NetServer, val share: String, val path: String) : Loc {
        override val name: String get() = if (path.isEmpty()) share else path.substringAfterLast('\\')
        override fun child(name: String): Loc = copy(path = SmbBrowser.join(path, name))
        fun sameShare(o: Share) = server.id == o.server.id && share.equals(o.share, ignoreCase = true)
    }
}

/** Space on a share, in bytes. */
data class Space(val free: Long, val total: Long)

/** "1.2 GB" etc. Kept here (not in util) so this file runs in plain JVM tests. */
fun sizeText(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB", "PB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1000 && i < units.lastIndex) { v /= 1024; i++ }
    return if (i == 0) "$bytes B" else String.format(java.util.Locale.UK, if (v < 10) "%.1f %s" else "%.0f %s", v, units[i])
}

/** Something to copy or move. */
data class Source(val loc: Loc, val isDir: Boolean, val size: Long) {
    companion object {
        fun of(f: File) = Source(Loc.Phone(f), f.isDirectory, if (f.isFile) f.length() else 0)
        fun of(s: NetServer, share: String, e: RemoteEntry) = Source(Loc.Share(s, share, e.path), e.isDir, e.size)
    }
}

/** One file or folder to make, worked out before copying so progress can show a total. */
private data class Step(val src: Loc, val dst: Loc, val size: Long, val isDir: Boolean)

/**
 * Talks to SMB servers (Unraid, Windows, a NAS) with smbj. Connections are kept open
 * and reused; if one drops, the next call reconnects once before giving up.
 */
class SmbBrowser {
    private val client = SMBClient(
        SmbConfig.builder()
            // Android's built-in crypto lacks MD4, which NTLM sign-in needs.
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(30, TimeUnit.SECONDS)
            // Bigger reads and writes per round trip (the server can still ask for smaller).
            .withBufferSize(BUFFER_SIZE)
            .build()
    )
    private val sessions = HashMap<String, Session>()
    /** Servers that took a username and password but quietly let us in as a guest instead. */
    private val guestFallback = HashSet<String>()
    private val shares = HashMap<String, DiskShare>()

    // ---------------------------------------------------------------- connections

    @Synchronized
    private fun session(s: NetServer): Session {
        sessions[s.id]?.let {
            if (it.connection.isConnected) return it
            sessions.remove(s.id)
        }
        // smbj hands back a pooled connection to the same host if it has one, so a connection
        // left over from a failed sign-in would be reused with no credits left (the
        // "Not enough credits (0 available)" error). Any failure here therefore force-closes it.
        val conn = client.connect(s.host.trim())
        val auth = if (s.username.isBlank()) {
            AuthenticationContext.guest()
        } else {
            AuthenticationContext(s.username.trim(), s.password.toCharArray(), s.domain.trim().ifBlank { null })
        }
        val session = try {
            conn.authenticate(auth)
        } catch (e: Exception) {
            runCatching { conn.close(true) }
            throw e
        }
        // Samba (Unraid) often treats a username or password it doesn't recognise as a guest
        // rather than refusing it. Guests can usually look but not change anything.
        if (s.username.isNotBlank() && session.isGuest) guestFallback += s.id else guestFallback -= s.id
        sessions[s.id] = session
        return session
    }

    @Synchronized
    private fun disk(s: NetServer, share: String): DiskShare {
        val key = "${s.id}/$share"
        shares[key]?.let { if (it.isConnected) return it }
        val d = session(s).connectShare(share) as? DiskShare
            ?: throw IOException("\"$share\" isn't a folder share")
        shares[key] = d
        return d
    }

    /** True if [s] has a username but the server signed us in as a guest. */
    fun signedInAsGuest(s: NetServer) = s.id in guestFallback

    /** Closes any open connection to [s], e.g. after its details are edited. */
    @Synchronized
    fun forget(s: NetServer) {
        // Shares aren't closed one by one: that waits for the server to answer, which a stuck
        // server never does, and every other call would queue up behind it. Force-closing the
        // connection drops them all at once without waiting.
        shares.keys.filter { it.startsWith("${s.id}/") }.forEach { shares.remove(it) }
        // force = true: a plain close() only lowers smbj's usage count and can leave a broken
        // connection in its pool, which the next connect() would hand straight back.
        sessions.remove(s.id)?.let { runCatching { it.connection.close(true) } }
    }

    /**
     * Runs [block] off the main thread. If the connection had dropped, reconnects and tries once
     * more, except for transfers ([retry] false), which could otherwise copy things twice.
     */
    private suspend fun <T> io(s: NetServer, retry: Boolean = true, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: FriendlyException) {
                throw e
            } catch (e: SMBApiException) {
                throw e // a real answer from the server (wrong password, no access…); retrying won't help
            } catch (e: Exception) {
                forget(s)
                if (!retry) throw e
                block()
            }
        }

    // ---------------------------------------------------------------- browsing

    /** The folder shares on [s], not counting hidden ones like IPC$. */
    suspend fun shares(s: NetServer): List<RemoteEntry> = io(s) {
        val transport = SMBTransportFactories.SRVSVC.getTransport(session(s))
        ServerService(transport).getShares1()
            .filter { (it.type and 0x0FFFFFFF) == 0 && !it.netName.endsWith("$") }
            .map { RemoteEntry(it.netName, isDir = true, size = 0, lastModified = 0, path = it.netName) }
    }

    suspend fun list(s: NetServer, share: String, path: String): List<RemoteEntry> = io(s) {
        disk(s, share).list(path)
            .filter { it.fileName != "." && it.fileName != ".." }
            .map {
                val attrs = it.fileAttributes
                val dir = EnumWithValue.EnumUtils.isSet(attrs, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
                RemoteEntry(
                    name = it.fileName,
                    isDir = dir,
                    size = if (dir) 0 else it.endOfFile,
                    lastModified = it.lastWriteTime.toEpochMillis(),
                    path = join(path, it.fileName),
                    hidden = it.fileName.startsWith(".") ||
                        EnumWithValue.EnumUtils.isSet(attrs, FileAttributes.FILE_ATTRIBUTE_HIDDEN),
                )
            }
    }

    // ---------------------------------------------------------------- changes

    suspend fun mkdir(s: NetServer, share: String, path: String) = io(s) { disk(s, share).mkdir(path) }

    suspend fun delete(s: NetServer, share: String, entry: RemoteEntry) = io(s) {
        val d = disk(s, share)
        try {
            if (entry.isDir) removeFolder(d, entry.path) else removeFile(d, entry.path)
        } catch (e: SMBApiException) {
            throw FriendlyException(deleteProblem(s, share, entry, e), e)
        }
    }

    /**
     * Deletes one file the way Windows does: if a plain delete is refused, it opens the file
     * asking to change its attributes as well, clears "read-only" if it's set, and deletes it.
     */
    private fun removeFile(d: DiskShare, path: String) {
        try {
            d.rm(path)
            return
        } catch (e: SMBApiException) {
            if (e.status.name !in RETRYABLE_DELETE) throw e
        }
        forceDelete(d, path, dir = false)
    }

    private fun removeFolder(d: DiskShare, path: String) {
        for (f in d.list(path)) {
            val name = f.fileName
            if (name == "." || name == "..") continue
            val child = join(path, name)
            if (EnumWithValue.EnumUtils.isSet(f.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)) {
                removeFolder(d, child)
            } else {
                removeFile(d, child)
            }
        }
        try {
            d.rmdir(path, false)
        } catch (e: SMBApiException) {
            if (e.status.name !in RETRYABLE_DELETE) throw e
            forceDelete(d, path, dir = true)
        }
    }

    private fun forceDelete(d: DiskShare, path: String, dir: Boolean) {
        d.open(
            path,
            EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES, AccessMask.FILE_WRITE_ATTRIBUTES, AccessMask.SYNCHRONIZE),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(if (dir) SMB2CreateOptions.FILE_DIRECTORY_FILE else SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        ).use { e ->
            val attrs = e.fileInformation.basicInformation.fileAttributes
            if (EnumWithValue.EnumUtils.isSet(attrs, FileAttributes.FILE_ATTRIBUTE_READONLY)) {
                var cleared = attrs and FileAttributes.FILE_ATTRIBUTE_READONLY.value.inv()
                if (cleared == 0L) cleared = FileAttributes.FILE_ATTRIBUTE_NORMAL.value
                e.setFileInformation(
                    FileBasicInformation(
                        FileBasicInformation.DONT_SET, FileBasicInformation.DONT_SET,
                        FileBasicInformation.DONT_SET, FileBasicInformation.DONT_SET, cleared,
                    ),
                )
            }
            e.deleteOnClose()
        }
    }

    /** Explains a refused delete, with what to check on the server. */
    private fun deleteProblem(s: NetServer, share: String, entry: RemoteEntry, e: SMBApiException): String {
        val what = "\"${entry.name}\""
        return when (e.status.name) {
            "STATUS_ACCESS_DENIED", "STATUS_CANNOT_DELETE" -> when {
                signedInAsGuest(s) ->
                    "${s.name} signed you in as a guest, which can only look, not change things. " +
                        "That happens when it doesn't recognise the username \"${s.username}\". " +
                        "Edit the server in Burrow and use the exact name of a user from Unraid's Users page."
                s.username.isBlank() ->
                    "You're connected to ${s.name} as a guest, which can only look. " +
                        "Edit the server in Burrow and add your Unraid username and password."
                else ->
                    "${s.name} wouldn't let ${s.username} delete $what. On Unraid, check Shares → $share → " +
                        "SMB security gives ${s.username} Read/Write. If the files were made by a Docker app, " +
                        "Tools → New Permissions on that share fixes who owns them."
            }
            "STATUS_SHARING_VIOLATION" -> "$what is open in another app, so it can't be deleted yet"
            else -> explain(e, s.host)
        }
    }

    suspend fun rename(s: NetServer, share: String, entry: RemoteEntry, newName: String) = io(s) {
        val target = join(parent(entry.path), newName)
        disk(s, share).open(
            entry.path,
            EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            null,
        ).use { it.rename(target) }
    }

    suspend fun exists(s: NetServer, share: String, path: String): Boolean = io(s) {
        val d = disk(s, share)
        d.fileExists(path) || d.folderExists(path)
    }

    // ---------------------------------------------------------------- single files (file picker, streaming)

    /** Details of one file or folder, or null if it isn't there. */
    suspend fun stat(s: NetServer, share: String, path: String): RemoteEntry? = io(s) {
        val d = disk(s, share)
        if (path.isEmpty()) return@io RemoteEntry(share, true, 0, 0, "")
        if (!d.fileExists(path) && !d.folderExists(path)) return@io null
        val info = d.getFileInformation(path)
        val dir = info.standardInformation.isDirectory
        val name = path.substringAfterLast('\\')
        RemoteEntry(
            name = name,
            isDir = dir,
            size = if (dir) 0 else info.standardInformation.endOfFile,
            lastModified = info.basicInformation.lastWriteTime.toEpochMillis(),
            path = path,
            hidden = name.startsWith("."),
        )
    }

    /** Makes an empty file. */
    suspend fun createFile(s: NetServer, share: String, path: String) = io(s) {
        disk(s, share).openFile(
            path, EnumSet.of(AccessMask.GENERIC_WRITE), null,
            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, null,
        ).close()
    }

    /**
     * Opens a file for reading or writing at any position, for other apps reading through the
     * file picker or a video player seeking around. The caller closes it.
     */
    suspend fun openRandom(s: NetServer, share: String, path: String, write: Boolean, truncate: Boolean): SmbFile = io(s) {
        val access = if (write) EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE) else EnumSet.of(AccessMask.GENERIC_READ)
        val disposition = when {
            !write -> SMB2CreateDisposition.FILE_OPEN
            truncate -> SMB2CreateDisposition.FILE_OVERWRITE_IF
            else -> SMB2CreateDisposition.FILE_OPEN_IF
        }
        disk(s, share).openFile(path, access, null, SMB2ShareAccess.ALL, disposition, null)
    }

    /** Free and total space on a share (on Unraid: the disks or pool the share lives on). */
    suspend fun space(s: NetServer, share: String): Space = io(s) {
        val info = disk(s, share).shareInformation
        Space(free = info.callerFreeSpace, total = info.totalSpace)
    }

    // ---------------------------------------------------------------- transfers

    /**
     * Copies (or moves) [sources] into the folder [destDir], which can be on the phone or on any
     * server. Never overwrites: clashing names get " (1)", " (2)"… If the Wi-Fi drops or the server
     * restarts part-way, it waits up to [patience] for it to come back and carries on from where
     * it stopped. Moving within one share is an instant rename; copying within one share happens
     * on the server itself. Returns where each source ended up.
     */
    suspend fun transfer(
        sources: List<Source>,
        destDir: Loc,
        move: Boolean,
        onProgress: (done: Long, total: Long, current: String) -> Unit,
        patience: Long = 10 * 60 * 1000L,
    ): List<Loc> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Loc>()
        val tops = mutableListOf<Pair<Source, Loc>>()
        val steps = mutableListOf<Step>()
        val reserved = mutableListOf<Loc>()
        for (src in sources) {
            coroutineContext.ensureActive()
            if (src.isDir && contains(src.loc, destDir)) throw FriendlyException("Can't put \"${src.loc.name}\" inside itself")
            if (move && parentOf(src.loc) == destDir) { results += src.loc; continue } // already there
            val target = retrying(listOf(destDir), patience, onProgress) { uniqueChild(destDir, src.loc.name, reserved) }
            reserved += target
            if (move && src.loc is Loc.Share && target is Loc.Share && src.loc.sameShare(target)) {
                retrying(listOf(target), patience, onProgress) { renameTo(src.loc, target.path) }
                results += target
                continue
            }
            tops += src to target
            retrying(listOf(src.loc), patience, onProgress) { plan(src.loc, src.isDir, src.size, target, steps) }
        }
        val total = steps.sumOf { it.size }
        checkRoom(destDir, total)
        var done = 0L
        for (step in steps) {
            coroutineContext.ensureActive()
            if (step.isDir) {
                retrying(listOf(step.dst), patience, onProgress) { makeDir(step.dst) }
            } else {
                copyFile(step, patience, onProgress = { n -> done += n; onProgress(done, total, step.dst.name) }, onWait = onProgress)
            }
        }
        if (move) {
            for ((src, _) in tops) {
                retrying(listOf(src.loc), patience, onProgress) { deleteLoc(src.loc, src.isDir) }
            }
        }
        results + tops.map { it.second }
    }

    /** Phone → server. Returns the local files that were sent completely (kept for older callers). */
    suspend fun upload(
        s: NetServer,
        share: String,
        files: List<File>,
        remoteDir: String,
        onProgress: (done: Long, total: Long, current: String) -> Unit,
    ): List<File> {
        transfer(files.map { Source.of(it) }, Loc.Share(s, share, remoteDir), move = false, onProgress = onProgress)
        return files
    }

    /** Server → phone. Returns the top-level files or folders created. */
    suspend fun download(
        s: NetServer,
        share: String,
        entries: List<RemoteEntry>,
        destDir: File,
        onProgress: (done: Long, total: Long, current: String) -> Unit,
    ): List<File> {
        destDir.mkdirs()
        return transfer(entries.map { Source.of(s, share, it) }, Loc.Phone(destDir), move = false, onProgress = onProgress)
            .mapNotNull { (it as? Loc.Phone)?.file }
    }

    private suspend fun plan(src: Loc, isDir: Boolean, size: Long, dst: Loc, out: MutableList<Step>) {
        out += Step(src, dst, if (isDir) 0 else size, isDir)
        if (!isDir) return
        when (src) {
            is Loc.Phone -> src.file.listFiles()?.sortedBy { it.name }?.forEach { c ->
                plan(Loc.Phone(c), c.isDirectory, if (c.isFile) c.length() else 0, dst.child(c.name), out)
            }
            is Loc.Share -> listNow(src.server, src.share, src.path).forEach { c ->
                plan(src.copy(path = c.path), c.isDir, c.size, dst.child(c.name), out)
            }
        }
    }

    /** Copies one file, carrying on from where it stopped if the connection drops. */
    private suspend fun copyFile(
        step: Step,
        patience: Long,
        onProgress: (Long) -> Unit,
        onWait: (Long, Long, String) -> Unit,
    ) {
        var offset = 0L
        var created = false
        // Both ends on the same server (even different shares, like a PC does): ask the server
        // to copy it itself, instead of sending every byte down to the phone and back up.
        var serverSide = step.src is Loc.Share && step.dst is Loc.Share && step.src.server.id == step.dst.server.id
        var lostAt = 0L
        try {
            while (true) {
                try {
                    openReader(step.src).use { r ->
                        openWriter(step.dst, create = !created).use { w ->
                            created = true
                            lostAt = 0L
                            // Same share: let the server copy it, in pieces so progress keeps moving.
                            if (serverSide && r is ShareReader && w is ShareWriter) {
                                try {
                                    while (offset < step.size) {
                                        coroutineContext.ensureActive()
                                        val n = minOf(SERVER_COPY_CHUNK, step.size - offset)
                                        // smbj only does this within one share; across shares we ask the server directly.
                                        if ((step.src as Loc.Share).sameShare(step.dst as Loc.Share)) r.file.remoteCopyTo(offset, w.file, offset, n)
                                        else copyChunks(r.file, w.file, offset, n)
                                        offset += n
                                        serverSideBytes += n
                                        onProgress(n)
                                    }
                                    return
                                } catch (e: IllegalArgumentException) {
                                    lastServerSideError = "${e.javaClass.simpleName}: ${e.message}"
                                    serverSide = false // not on one connection: send the bytes through the phone
                                } catch (e: SMBApiException) {
                                    lastServerSideError = "${e.javaClass.simpleName}: ${e.status} ${e.message}"
                                    serverSide = false // the server can't do it: send the bytes through the phone
                                } catch (e: SMBRuntimeException) {
                                    if (e.cause != null && isConnectionProblem(e.cause!!)) throw e
                                    lastServerSideError = "${e.javaClass.simpleName}: ${e.message} / ${e.cause}"
                                    serverSide = false
                                }
                            }
                            relay(r, w, offset) { n -> offset += n; onProgress(n) }
                        }
                    }
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isConnectionProblem(e)) throw e
                    if (lostAt == 0L) lostAt = System.currentTimeMillis()
                    waitForServers(listOf(step.src, step.dst), lostAt, patience, e) { msg -> onWait(-1, -1, msg) }
                }
            }
        } catch (e: Throwable) {
            // Don't leave half a file behind
            if (created) withContext(NonCancellable) { runCatching { deleteLoc(step.dst, false) } }
            throw e
        }
    }

    /**
     * Copies through the phone with reading and writing overlapped: the next piece is read while
     * the last is being written, so a share-to-share copy isn't waiting on one round trip at a time.
     * Returns how far it got (the offset to resume from if it stops).
     */
    private suspend fun relay(r: Reader, w: Writer, start: Long, onProgress: (Long) -> Unit): Long = coroutineScope {
        val pieces = Channel<Pair<ByteArray, Int>>(capacity = 3)
        val free = Channel<ByteArray>(capacity = 4).apply { repeat(4) { trySend(ByteArray(COPY_BUFFER)) } }
        var written = start
        val reader = launch(Dispatchers.IO) {
            var at = start
            try {
                while (true) {
                    val buf = free.receive()
                    val n = r.read(buf, at)
                    if (n <= 0) break
                    pieces.send(buf to n)
                    at += n
                }
            } finally {
                pieces.close()
            }
        }
        try {
            for ((buf, n) in pieces) {
                coroutineContext.ensureActive()
                w.write(buf, written, n)
                written += n
                onProgress(n.toLong())
                free.trySend(buf)
            }
            reader.join()
        } catch (e: Throwable) {
            reader.cancel()
            throw e
        }
        written
    }

    /**
     * Server-side copy between two open files on one server, even on different shares
     * (FSCTL_SRV_COPYCHUNK_WRITE, what Windows uses). In requests of up to 16 x 1 MB.
     */
    private fun copyChunks(src: SmbFile, dst: SmbFile, start: Long, length: Long) {
        val key = src.ioctl(FSCTL_SRV_REQUEST_RESUME_KEY, true, ByteArray(0), 0, 0).copyOf(24)
        var at = 0L
        while (at < length) {
            val chunks = ArrayList<Pair<Long, Int>>()
            var batch = 0L
            while (chunks.size < 16 && at + batch < length) {
                val n = minOf(1L shl 20, length - at - batch).toInt()
                chunks += (start + at + batch) to n
                batch += n
            }
            val buf = java.nio.ByteBuffer.allocate(32 + chunks.size * 24).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            buf.put(key)
            buf.putInt(chunks.size)
            buf.putInt(0)
            chunks.forEach { (off, n) ->
                buf.putLong(off)
                buf.putLong(off)
                buf.putInt(n)
                buf.putInt(0)
            }
            val out = dst.ioctl(FSCTL_SRV_COPYCHUNK_WRITE, true, buf.array(), 0, buf.position())
            val written = if (out.size >= 12) java.nio.ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(8).toLong() else batch
            if (written <= 0) throw SMBRuntimeException("The server copied nothing")
            at += written
        }
    }

    /** Why the last server-side copy wasn't possible (for tests and diagnostics). */
    @Volatile
    var lastServerSideError: String? = null
        private set

    /** Bytes copied server-side since this browser was made (for tests and diagnostics). */
    @Volatile
    var serverSideBytes = 0L
        private set

    /** Stops before starting if the files clearly won't fit, rather than failing part-way. */
    private suspend fun checkRoom(dest: Loc, needed: Long) {
        if (needed <= 0) return
        val free = when (dest) {
            is Loc.Phone -> runCatching { (generateSequence(dest.file) { it.parentFile }.firstOrNull { it.exists() } ?: dest.file).usableSpace }.getOrNull()
            is Loc.Share -> runCatching { space(dest.server, dest.share).free }.getOrNull()
        } ?: return
        if (free in 1 until needed) {
            val where = if (dest is Loc.Share) "${dest.server.label} › ${dest.share}" else "this phone"
            throw FriendlyException("Not enough space on $where: needs ${sizeText(needed)}, only ${sizeText(free)} free")
        }
    }

    /** Runs a small step, waiting for the server to come back if the connection drops. */
    private suspend fun <T> retrying(
        locs: List<Loc>,
        patience: Long,
        onWait: (Long, Long, String) -> Unit,
        block: suspend () -> T,
    ): T {
        var lostAt = 0L
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isConnectionProblem(e)) throw e
                if (lostAt == 0L) lostAt = System.currentTimeMillis()
                waitForServers(locs, lostAt, patience, e) { msg -> onWait(-1, -1, msg) }
            }
        }
    }

    /** Waits until every server involved answers again, or gives up after [patience]. */
    private suspend fun waitForServers(locs: List<Loc>, lostAt: Long, patience: Long, cause: Exception, onWait: (String) -> Unit) {
        val servers = locs.filterIsInstance<Loc.Share>().map { it.server }.distinctBy { it.id }
        if (servers.isEmpty()) throw cause
        var pause = 2_000L
        while (true) {
            if (System.currentTimeMillis() - lostAt > patience) {
                throw FriendlyException("Lost the connection to ${servers.first().label} and it didn't come back", cause)
            }
            onWait("Waiting for ${servers.first().label} to come back…")
            delay(pause)
            pause = minOf(pause * 2, 15_000L)
            servers.forEach { forget(it) }
            val ok = servers.all { s -> runCatching { session(s) }.isSuccess }
            if (ok) return
        }
    }

    private fun isConnectionProblem(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            when (t) {
                is SMBApiException, is FriendlyException -> return false
                is TransportException, is SocketException, is SocketTimeoutException, is ConnectException,
                is NoRouteToHostException, is TimeoutException, is java.io.EOFException,
                is UnknownHostException -> return true
                is SMBRuntimeException -> if (t.cause == null) return true
            }
            t = t.cause
        }
        return false
    }

    // ---- ends of a copy

    private interface Reader : java.io.Closeable { fun read(buf: ByteArray, offset: Long): Int }
    private interface Writer : java.io.Closeable { fun write(buf: ByteArray, offset: Long, len: Int) }

    private class PhoneReader(file: File) : Reader {
        private val raf = RandomAccessFile(file, "r")
        override fun read(buf: ByteArray, offset: Long): Int { raf.seek(offset); return raf.read(buf) }
        override fun close() = raf.close()
    }

    private class PhoneWriter(file: File, create: Boolean) : Writer {
        private val raf: RandomAccessFile
        init {
            if (create && file.exists()) throw FriendlyException("\"${file.name}\" already exists")
            file.parentFile?.mkdirs()
            raf = RandomAccessFile(file, "rw")
        }
        override fun write(buf: ByteArray, offset: Long, len: Int) { raf.seek(offset); raf.write(buf, 0, len) }
        override fun close() = raf.close()
    }

    private class ShareReader(val file: SmbFile) : Reader {
        override fun read(buf: ByteArray, offset: Long): Int = file.read(buf, offset, 0, buf.size)
        override fun close() = file.close()
    }

    private class ShareWriter(val file: SmbFile) : Writer {
        override fun write(buf: ByteArray, offset: Long, len: Int) {
            file.write(buf, offset, 0, len)
        }
        override fun close() = file.close()
    }

    private fun openReader(l: Loc): Reader = when (l) {
        is Loc.Phone -> PhoneReader(l.file)
        is Loc.Share -> ShareReader(
            disk(l.server, l.share).openFile(
                l.path, EnumSet.of(AccessMask.GENERIC_READ), null,
                SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
            )
        )
    }

    private fun openWriter(l: Loc, create: Boolean): Writer = when (l) {
        is Loc.Phone -> PhoneWriter(l.file, create)
        is Loc.Share -> ShareWriter(
            disk(l.server, l.share).openFile(
                l.path, EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE), null,
                SMB2ShareAccess.ALL,
                if (create) SMB2CreateDisposition.FILE_CREATE else SMB2CreateDisposition.FILE_OPEN,
                null,
            )
        )
    }

    private fun makeDir(l: Loc) {
        when (l) {
            is Loc.Phone -> if (!l.file.isDirectory && !l.file.mkdirs()) throw FriendlyException("Couldn't make the folder \"${l.file.name}\"")
            is Loc.Share -> disk(l.server, l.share).let { if (!it.folderExists(l.path)) it.mkdir(l.path) }
        }
    }

    private fun deleteLoc(l: Loc, isDir: Boolean) {
        when (l) {
            is Loc.Phone -> if (l.file.exists() && !l.file.deleteRecursively()) throw FriendlyException("Couldn't remove \"${l.file.name}\"")
            is Loc.Share -> disk(l.server, l.share).let { d ->
                if (isDir) removeFolder(d, l.path) else if (d.fileExists(l.path)) removeFile(d, l.path)
            }
        }
    }

    private fun renameTo(l: Loc.Share, newPath: String) {
        disk(l.server, l.share).open(
            l.path, EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null,
            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
        ).use { it.rename(newPath) }
    }

    /** A free name for [name] inside [dir], also avoiding names already picked in this batch. */
    private fun uniqueChild(dir: Loc, name: String, reserved: List<Loc>): Loc {
        fun taken(n: String): Boolean {
            val c = dir.child(n)
            if (c in reserved) return true
            return when (c) {
                is Loc.Phone -> c.file.exists()
                is Loc.Share -> disk(c.server, c.share).let { it.fileExists(c.path) || it.folderExists(c.path) }
            }
        }
        if (!taken(name)) return dir.child(name)
        val (base, ext) = splitName(name)
        var i = 1
        while (taken("$base ($i)$ext")) i++
        return dir.child("$base ($i)$ext")
    }

    private fun listNow(s: NetServer, share: String, path: String): List<RemoteEntry> =
        disk(s, share).list(path)
            .filter { it.fileName != "." && it.fileName != ".." }
            .map {
                val dir = EnumWithValue.EnumUtils.isSet(it.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
                RemoteEntry(it.fileName, dir, if (dir) 0 else it.endOfFile, it.lastWriteTime.toEpochMillis(), join(path, it.fileName))
            }

    private fun parentOf(l: Loc): Loc = when (l) {
        is Loc.Phone -> Loc.Phone(l.file.parentFile ?: l.file)
        is Loc.Share -> l.copy(path = parent(l.path))
    }

    /** True if [inner] is [outer] or somewhere inside it. */
    private fun contains(outer: Loc, inner: Loc): Boolean = when {
        outer is Loc.Phone && inner is Loc.Phone -> {
            val o = outer.file.canonicalPath
            val i = inner.file.canonicalPath
            i == o || i.startsWith("$o/")
        }
        outer is Loc.Share && inner is Loc.Share && outer.sameShare(inner) ->
            inner.path.equals(outer.path, true) || inner.path.startsWith(outer.path + "\\", true)
        else -> false
    }

    companion object {
        private const val FSCTL_SRV_REQUEST_RESUME_KEY = 0x00140078
        private const val FSCTL_SRV_COPYCHUNK_WRITE = 0x001480F2
        private const val COPY_BUFFER = 4 shl 20
        private const val BUFFER_SIZE = 4 shl 20
        /** Server-side copies go in pieces this big, so progress keeps moving. */
        private const val SERVER_COPY_CHUNK = 64L shl 20

        /** Delete refusals that a second, Windows-style attempt can get past. */
        private val RETRYABLE_DELETE = setOf("STATUS_ACCESS_DENIED", "STATUS_CANNOT_DELETE")

        fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir\\$name"
        fun parent(path: String) = path.substringBeforeLast('\\', "")

        private fun splitName(name: String): Pair<String, String> {
            val dot = name.lastIndexOf('.')
            return if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
        }

        /** A plain-English explanation of what went wrong. */
        fun explain(e: Throwable, host: String): String {
            var t: Throwable? = e
            while (t != null) {
                when (t) {
                    is FriendlyException -> return t.message ?: "Something went wrong"
                    is SMBApiException -> return when (val status = t.status.name) {
                        "STATUS_LOGON_FAILURE" -> "Wrong username or password"
                        "STATUS_ACCESS_DENIED" -> "You don't have permission to do that"
                        "STATUS_BAD_NETWORK_NAME" -> "That share doesn't exist"
                        "STATUS_OBJECT_NAME_COLLISION" -> "Something with that name already exists"
                        "STATUS_OBJECT_NAME_NOT_FOUND", "STATUS_OBJECT_PATH_NOT_FOUND" -> "It's not there any more"
                        "STATUS_DIRECTORY_NOT_EMPTY" -> "That folder isn't empty"
                        "STATUS_DISK_FULL" -> "The server is full"
                        "STATUS_ACCOUNT_DISABLED", "STATUS_ACCOUNT_RESTRICTION" -> "That account isn't allowed to sign in"
                        else -> "The server said: " + status.removePrefix("STATUS_").lowercase().replace('_', ' ')
                    }
                    is SMBRuntimeException -> if (t.message?.contains("credits") == true) {
                        return "The connection to $host got stuck. Try again."
                    }
                    is TimeoutException -> return "$host took too long to answer. Try again."
                    is UnknownHostException -> return "Couldn't find \"$host\". Try its IP address instead."
                    is ConnectException, is NoRouteToHostException, is SocketTimeoutException ->
                        return "Couldn't reach $host. Check you're on the same Wi-Fi and file sharing (SMB) is on."
                }
                t = t.cause
            }
            return e.message?.takeIf { it.isNotBlank() } ?: "Something went wrong"
        }
    }
}
