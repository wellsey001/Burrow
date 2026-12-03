package com.wellsey.burrow.net

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Deletes on a real Samba share set up like a typical Unraid "Secure" share: guests can read,
 * the user "wellsey" can write. Only runs when SAMBA_TEST=1 (the samba-test workflow).
 */
class SambaDeleteTest {
    private val host = System.getenv("SAMBA_HOST") ?: "127.0.0.1"
    private val good = NetServer(name = "Tower", host = host, username = "wellsey", password = "secret")
    private val wrong = NetServer(name = "Tower", host = host, username = "wellsey", password = "nope")

    private fun enabled() = assumeTrue(System.getenv("SAMBA_TEST") == "1")

    private fun entry(smb: SmbBrowser, s: NetServer, name: String): RemoteEntry = runBlocking {
        smb.list(s, "media", "").first { it.name == name }
    }

    private fun names(smb: SmbBrowser, s: NetServer) = runBlocking { smb.list(s, "media", "").map { it.name } }

    @Test
    fun deletesAPlainFile() {
        enabled()
        val smb = SmbBrowser()
        runBlocking { smb.delete(good, "media", entry(smb, good, "plain.txt")) }
        assertFalse("plain.txt" in names(smb, good))
        assertFalse(smb.signedInAsGuest(good))
    }

    @Test
    fun deletesAReadOnlyFile() {
        enabled()
        val smb = SmbBrowser()
        runBlocking { smb.delete(good, "media", entry(smb, good, "readonly.txt")) }
        assertFalse("readonly.txt" in names(smb, good))
    }

    @Test
    fun deletesAFolderWithReadOnlyFilesInside() {
        enabled()
        val smb = SmbBrowser()
        runBlocking { smb.delete(good, "media", entry(smb, good, "Season 1")) }
        assertFalse("Season 1" in names(smb, good))
    }

    @Test
    fun wrongPasswordIsExplained() {
        enabled()
        val smb = SmbBrowser()
        // Samba lets a wrong password in as a guest, who can still browse...
        val e = entry(smb, wrong, "keep.txt")
        assertTrue("should be flagged as a guest sign-in", smb.signedInAsGuest(wrong))
        // ...but not delete, and the message should say why
        try {
            runBlocking { smb.delete(wrong, "media", e) }
            fail("a guest shouldn't be able to delete")
        } catch (ex: Exception) {
            val msg = SmbBrowser.explain(ex, host)
            println("Guest delete message: $msg")
            assertTrue(msg, msg.contains("guest"))
        }
        assertTrue("keep.txt" in names(smb, good))
    }

    @Test
    fun deniedUserGetsHelpfulMessage() {
        enabled()
        val reader = NetServer(name = "Tower", host = host, username = "reader", password = "secret")
        val smb = SmbBrowser()
        val e = entry(smb, reader, "keep.txt")
        try {
            runBlocking { smb.delete(reader, "media", e) }
            fail("a read-only user shouldn't be able to delete")
        } catch (ex: Exception) {
            val msg = SmbBrowser.explain(ex, host)
            println("Read-only user message: $msg")
            assertTrue(msg, msg.contains("Read/Write"))
        }
        assertEquals(true, "keep.txt" in names(smb, good))
    }
}
