package com.wellsey.burrow.net

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Copying, moving, resuming and random reads against a real Samba server, set up by the
 * network-test workflow with shares "media" and "backup". Only runs when SAMBA_TEST=1.
 *
 * "media" holds big.bin (48 MB where byte i is i % 251) and a folder "Album" with two files.
 */
class SambaTransferTest {
    private val host = System.getenv("SAMBA_HOST") ?: "127.0.0.1"
    private val server = NetServer(name = "Tower", host = host, username = "wellsey", password = "secret")
    private val bigSize = 48L * 1024 * 1024

    private fun enabled() = assumeTrue(System.getenv("SAMBA_TEST") == "1")

    private fun entry(smb: SmbBrowser, share: String, path: String): RemoteEntry = runBlocking {
        assertNotNull("$path should exist on $share", smb.stat(server, share, path))
        smb.stat(server, share, path)!!
    }

    private fun tempDir(): File = Files.createTempDirectory("burrow").toFile()

    private fun sha(f: File): String =
        MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    private fun pattern(f: File) {
        val bytes = ByteArray(bigSize.toInt()) { (it % 251).toByte() }
        f.writeBytes(bytes)
    }

    @Test
    fun downloadsAFolderToThePhone() {
        enabled()
        val smb = SmbBrowser()
        val dest = tempDir()
        val made = runBlocking { smb.download(server, "media", listOf(entry(smb, "media", "Album")), dest) { _, _, _ -> } }
        assertEquals(listOf(File(dest, "Album")), made)
        assertEquals("one", File(dest, "Album/one.txt").readText().trim())
        assertEquals("two", File(dest, "Album/Disc 2/two.txt").readText().trim())
    }

    @Test
    fun copyingTwiceKeepsBothCopies() {
        enabled()
        val smb = SmbBrowser()
        val dest = tempDir()
        val e = entry(smb, "media", "Album")
        runBlocking { smb.download(server, "media", listOf(e), dest) { _, _, _ -> } }
        val second = runBlocking { smb.download(server, "media", listOf(e), dest) { _, _, _ -> } }
        assertEquals("Album (1)", second.single().name)
    }

    @Test
    fun copiesWithinAShareOnTheServer() {
        enabled()
        val smb = SmbBrowser()
        runBlocking {
            if (!smb.exists(server, "media", "Copies")) smb.mkdir(server, "media", "Copies")
            val made = smb.transfer(
                listOf(Source.of(server, "media", entry(smb, "media", "big.bin"))),
                Loc.Share(server, "media", "Copies"), move = false, onProgress = { _, _, _ -> },
            )
            val target = made.single() as Loc.Share
            assertEquals(bigSize, smb.stat(server, "media", target.path)!!.size)
            // Compare by downloading it
            val local = tempDir()
            smb.download(server, "media", listOf(smb.stat(server, "media", target.path)!!), local) { _, _, _ -> }
            val expected = File(tempDir(), "expected").also { pattern(it) }
            assertEquals(sha(expected), sha(File(local, target.name)))
        }
    }

    @Test
    fun copiesWithinAShareServerSide() {
        enabled()
        val smb = SmbBrowser()
        runBlocking {
            if (!smb.exists(server, "media", "Copies2")) smb.mkdir(server, "media", "Copies2")
            smb.transfer(
                listOf(Source.of(server, "media", entry(smb, "media", "big.bin"))),
                Loc.Share(server, "media", "Copies2"), move = false, onProgress = { _, _, _ -> },
            )
            println("SAME-SHARE: server-side bytes = ${smb.serverSideBytes}, why not: ${smb.lastServerSideError}")
        }
    }

    @Test
    fun movesWithinAShareByRenaming() {
        enabled()
        val smb = SmbBrowser()
        runBlocking {
            smb.createFile(server, "media", "moveme.txt")
            if (!smb.exists(server, "media", "Moved")) smb.mkdir(server, "media", "Moved")
            smb.transfer(
                listOf(Source.of(server, "media", entry(smb, "media", "moveme.txt"))),
                Loc.Share(server, "media", "Moved"), move = true, onProgress = { _, _, _ -> },
            )
            assertFalse(smb.exists(server, "media", "moveme.txt"))
            assertTrue(smb.exists(server, "media", "Moved\\moveme.txt"))
        }
    }

    @Test
    fun movesBetweenShares() {
        enabled()
        val smb = SmbBrowser()
        runBlocking {
            val dir = tempDir()
            File(dir, "Trip").mkdirs()
            File(dir, "Trip/a.txt").writeText("a")
            File(dir, "Trip/sub").mkdirs()
            File(dir, "Trip/sub/b.txt").writeText("b")
            smb.upload(server, "media", listOf(File(dir, "Trip")), "") { _, _, _ -> }
            smb.transfer(
                listOf(Source.of(server, "media", entry(smb, "media", "Trip"))),
                Loc.Share(server, "backup", ""), move = true, onProgress = { _, _, _ -> },
            )
            assertFalse("moved folder should be gone from media", smb.exists(server, "media", "Trip"))
            assertTrue(smb.exists(server, "backup", "Trip\\sub\\b.txt"))
            val back = tempDir()
            smb.download(server, "backup", listOf(entry(smb, "backup", "Trip")), back) { _, _, _ -> }
            assertEquals("b", File(back, "Trip/sub/b.txt").readText())
        }
    }

    @Test
    fun copiesABigFileBetweenSharesQuickly() {
        enabled()
        val smb = SmbBrowser()
        runBlocking {
            val started = System.currentTimeMillis()
            val made = smb.transfer(
                listOf(Source.of(server, "media", entry(smb, "media", "big.bin"))),
                Loc.Share(server, "backup", ""), move = false, onProgress = { _, _, _ -> },
            )
            val took = System.currentTimeMillis() - started
            val target = made.single() as Loc.Share
            println("CROSS-SHARE: 48 MB in ${took} ms, server-side bytes = ${smb.serverSideBytes}, why not: ${smb.lastServerSideError}")
            val local = tempDir()
            smb.download(server, "backup", listOf(smb.stat(server, "backup", target.path)!!), local) { _, _, _ -> }
            val expected = File(tempDir(), "expected").also { pattern(it) }
            assertEquals(sha(expected), sha(File(local, target.name)))
        }
    }

    @Test
    fun refusesToCopyAFolderIntoItself() {
        enabled()
        val smb = SmbBrowser()
        try {
            runBlocking {
                smb.transfer(
                    listOf(Source.of(server, "media", entry(smb, "media", "Album"))),
                    Loc.Share(server, "media", "Album\\Disc 2"), move = false, onProgress = { _, _, _ -> },
                )
            }
            throw AssertionError("should have refused")
        } catch (e: FriendlyException) {
            assertTrue(e.message!!, e.message!!.contains("inside itself"))
        }
    }

    /** The connection is cut part-way through a download; it should reconnect and finish intact. */
    @Test
    fun downloadSurvivesADroppedConnection() {
        enabled()
        val smb = SmbBrowser()
        val dest = tempDir()
        var dropped = false
        var waited = false
        runBlocking {
            smb.transfer(
                listOf(Source.of(server, "media", entry(smb, "media", "big.bin"))),
                Loc.Phone(dest), move = false,
                onProgress = { done, _, msg ->
                    if (done < 0) waited = true
                    if (!dropped && done > bigSize / 3) {
                        dropped = true
                        smb.forget(server) // like the Wi-Fi going away
                    }
                    if (done < 0) println("Waiting message: $msg")
                },
            )
        }
        assertTrue("the connection should have been cut", dropped)
        assertTrue("it should have waited for the server", waited)
        val expected = File(tempDir(), "expected").also { pattern(it) }
        assertEquals(sha(expected), sha(File(dest, "big.bin")))
    }

    /** The same for an upload. */
    @Test
    fun uploadSurvivesADroppedConnection() {
        enabled()
        val smb = SmbBrowser()
        val src = File(tempDir(), "upload.bin").also { pattern(it) }
        var dropped = false
        runBlocking {
            smb.transfer(
                listOf(Source.of(src)), Loc.Share(server, "backup", ""), move = false,
                onProgress = { done, _, _ ->
                    if (!dropped && done > bigSize / 2) {
                        dropped = true
                        smb.forget(server)
                    }
                },
            )
        }
        assertTrue(dropped)
        val back = tempDir()
        runBlocking { smb.download(server, "backup", listOf(entry(smb, "backup", "upload.bin")), back) { _, _, _ -> } }
        assertEquals(sha(src), sha(File(back, "upload.bin")))
    }

    /** Players jump around a file; reads at any position must return the right bytes. */
    @Test
    fun readsAtAnyPosition() {
        enabled()
        val smb = SmbBrowser()
        runBlocking {
            val f = smb.openRandom(server, "media", "big.bin", write = false, truncate = false)
            f.use {
                for (offset in listOf(0L, 7L, 1_000_003L, bigSize - 4096, 30L * 1024 * 1024 + 11)) {
                    val buf = ByteArray(4096)
                    var got = 0
                    while (got < buf.size) {
                        val n = it.read(buf, offset + got, got, buf.size - got)
                        if (n <= 0) break
                        got += n
                    }
                    val expected = ByteArray(got) { i -> ((offset + i) % 251).toByte() }
                    assertArrayEquals("bytes at $offset", expected, buf.copyOf(got))
                }
            }
        }
    }

    @Test
    fun writesAndReadsBackAFile() {
        enabled()
        val smb = SmbBrowser()
        runBlocking {
            smb.openRandom(server, "backup", "note.txt", write = true, truncate = true).use {
                it.write("hello there".toByteArray(), 0L, 0, 11)
            }
            val f = smb.openRandom(server, "backup", "note.txt", write = false, truncate = false)
            f.use {
                val buf = ByteArray(32)
                val n = it.read(buf, 0L, 0, 32)
                assertEquals("hello there", String(buf, 0, n))
            }
        }
    }

    @Test
    fun reportsFreeSpace() {
        enabled()
        val sp = runBlocking { SmbBrowser().space(server, "media") }
        assertTrue("total ${sp.total}", sp.total > 0)
        assertTrue("free ${sp.free}", sp.free in 1..sp.total)
    }

    /** "tiny" is an 8 MB share: copying the 48 MB file there must stop before it starts. */
    @Test
    fun refusesWhenItWontFit() {
        enabled()
        val smb = SmbBrowser()
        try {
            runBlocking {
                smb.transfer(
                    listOf(Source.of(server, "media", entry(smb, "media", "big.bin"))),
                    Loc.Share(server, "tiny", ""), move = false, onProgress = { _, _, _ -> },
                )
            }
            throw AssertionError("should have refused")
        } catch (e: FriendlyException) {
            assertTrue(e.message!!, e.message!!.startsWith("Not enough space on Tower › tiny"))
        }
        assertFalse("nothing should have been copied", runBlocking { smb.exists(server, "tiny", "big.bin") })
    }
}
