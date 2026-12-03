package com.wellsey.burrow.net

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
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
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

/** One file to transfer, worked out before copying so progress can show a total. */
private data class Transfer(val remote: String, val local: File, val size: Long, val isDir: Boolean)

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
        shares.keys.filter { it.startsWith("${s.id}/") }.forEach { k ->
            runCatching { shares.remove(k)?.close() }
        }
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

    // ---------------------------------------------------------------- transfers

    /**
     * Copies [entries] from the server into [destDir] (folders included), never overwriting.
     * Calls [onProgress] with bytes done / total. Returns the top-level files or folders created.
     */
    suspend fun download(
        s: NetServer,
        share: String,
        entries: List<RemoteEntry>,
        destDir: File,
        onProgress: (done: Long, total: Long, current: String) -> Unit,
    ): List<File> = io(s, retry = false) {
        val d = disk(s, share)
        val plan = mutableListOf<Transfer>()
        val tops = mutableListOf<File>()
        for (e in entries) {
            val top = uniqueLocal(destDir, e.name, tops)
            tops += top
            planDownload(s, share, e, top, plan)
        }
        val total = plan.sumOf { it.size }
        var done = 0L
        destDir.mkdirs()
        for (t in plan) {
            coroutineContext.ensureActive()
            if (t.isDir) {
                t.local.mkdirs(); continue
            }
            t.local.parentFile?.mkdirs()
            try {
                d.openFile(
                    t.remote, EnumSet.of(AccessMask.GENERIC_READ), null,
                    SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
                ).use { f ->
                    f.inputStream.use { input ->
                        FileOutputStream(t.local).use { out ->
                            pump(input, out) { n -> done += n; onProgress(done, total, t.local.name) }
                        }
                    }
                }
            } catch (e: Throwable) {
                t.local.delete() // don't leave half a file behind
                throw e
            }
        }
        tops
    }

    private suspend fun planDownload(s: NetServer, share: String, e: RemoteEntry, local: File, plan: MutableList<Transfer>) {
        if (!e.isDir) {
            plan += Transfer(e.path, local, e.size, false)
            return
        }
        plan += Transfer(e.path, local, 0, true)
        for (child in list(s, share, e.path)) {
            coroutineContext.ensureActive()
            planDownload(s, share, child, File(local, child.name), plan)
        }
    }

    /**
     * Copies local [files] (folders included) into [remoteDir] on the server, never overwriting.
     * Returns the local files that were sent completely.
     */
    suspend fun upload(
        s: NetServer,
        share: String,
        files: List<File>,
        remoteDir: String,
        onProgress: (done: Long, total: Long, current: String) -> Unit,
    ): List<File> = io(s, retry = false) {
        val d = disk(s, share)
        val total = files.sumOf { f ->
            if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()
        }
        var done = 0L
        val sent = mutableListOf<File>()
        for (top in files) {
            coroutineContext.ensureActive()
            val name = uniqueRemote(d, remoteDir, top.name)
            val base = join(remoteDir, name)
            for (f in top.walkTopDown()) {
                coroutineContext.ensureActive()
                val rel = f.relativeTo(top).path.replace('/', '\\')
                val target = if (rel.isEmpty()) base else join(base, rel)
                if (f.isDirectory) {
                    if (!d.folderExists(target)) d.mkdir(target)
                    continue
                }
                FileInputStream(f).use { input ->
                    d.openFile(
                        target, EnumSet.of(AccessMask.GENERIC_WRITE), null,
                        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, null,
                    ).use { rf ->
                        rf.outputStream.use { out ->
                            pump(input, out) { n -> done += n; onProgress(done, total, f.name) }
                        }
                    }
                }
            }
            sent += top
        }
        sent
    }

    private suspend fun pump(input: InputStream, out: OutputStream, onBytes: (Int) -> Unit) {
        val buf = ByteArray(256 * 1024)
        while (true) {
            coroutineContext.ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            onBytes(n)
        }
    }

    private fun uniqueRemote(d: DiskShare, dir: String, name: String): String {
        fun taken(n: String) = join(dir, n).let { d.fileExists(it) || d.folderExists(it) }
        if (!taken(name)) return name
        val (base, ext) = splitName(name)
        var i = 1
        while (taken("$base ($i)$ext")) i++
        return "$base ($i)$ext"
    }

    private fun uniqueLocal(dir: File, name: String, reserved: List<File>): File {
        fun taken(f: File) = f.exists() || f in reserved
        var target = File(dir, name)
        if (!taken(target)) return target
        val (base, ext) = splitName(name)
        var i = 1
        while (taken(target)) target = File(dir, "$base (${i++})$ext")
        return target
    }

    companion object {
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
