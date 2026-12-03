package com.wellsey.burrow

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wellsey.burrow.net.NetServer
import com.wellsey.burrow.net.Network
import com.wellsey.burrow.net.ShareProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Burrow's file-picker provider on a real phone (an emulator), talking to Samba on the host
 * machine (10.0.2.2): what other apps see when they open, play or save files on a server.
 */
@RunWith(AndroidJUnit4::class)
class ShareProviderTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val auth = ShareProvider.AUTHORITY
    private val server = NetServer(id = "test-tower", name = "Tower", host = "10.0.2.2", username = "wellsey", password = "secret")
    private val bigSize = 48L * 1024 * 1024

    @Before
    fun addServer() {
        Network.save(ctx, server)
    }

    private fun children(docId: String): Map<String, Pair<String, String>> {
        val uri = DocumentsContract.buildChildDocumentsUri(auth, docId)
        val out = mutableMapOf<String, Pair<String, String>>()
        ctx.contentResolver.query(uri, null, null, null, null)!!.use { c ->
            val error = c.extras?.getString(DocumentsContract.EXTRA_ERROR)
            if (error != null) throw AssertionError("Listing $docId failed: $error")
            while (c.moveToNext()) {
                out[c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME))] =
                    c.getString(c.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)) to
                        c.getString(c.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE))
            }
        }
        return out
    }

    private fun doc(id: String): Uri = DocumentsContract.buildDocumentUri(auth, id)

    @Test
    fun serverShowsUpAsAPlace() {
        val uri = DocumentsContract.buildRootsUri(auth)
        val titles = mutableListOf<String>()
        ctx.contentResolver.query(uri, null, null, null, null)!!.use { c ->
            while (c.moveToNext()) titles += c.getString(c.getColumnIndexOrThrow(DocumentsContract.Root.COLUMN_TITLE))
        }
        assertTrue("roots were $titles", "Tower" in titles)
    }

    @Test
    fun browsesSharesAndFolders() {
        val shares = children(server.id)
        assertTrue("shares were ${shares.keys}", "media" in shares.keys)
        val media = children(shares.getValue("media").first)
        assertTrue("media had ${media.keys}", "big.bin" in media.keys && "Album" in media.keys)
        assertEquals(Document.MIME_TYPE_DIR, media.getValue("Album").second)
        val album = children(media.getValue("Album").first)
        assertTrue("Album had ${album.keys}", "one.txt" in album.keys)
    }

    /** What a video player does: open the file and jump around in it. */
    @Test
    fun readsAndSeeksLikeAPlayer() {
        val media = children(children(server.id).getValue("media").first)
        val id = media.getValue("big.bin").first
        ctx.contentResolver.openFileDescriptor(doc(id), "r")!!.use { pfd ->
            assertEquals(bigSize, pfd.statSize)
            FileInputStream(pfd.fileDescriptor).use { input ->
                val ch = input.channel
                for (offset in listOf(0L, 40L * 1024 * 1024 + 5, 9_999_991L, bigSize - 1000, 123L)) {
                    ch.position(offset)
                    val buf = java.nio.ByteBuffer.allocate(1000)
                    while (buf.hasRemaining() && ch.read(buf) > 0) Unit
                    val expected = ByteArray(1000) { i -> ((offset + i) % 251).toByte() }
                    assertArrayEquals("bytes at $offset", expected, buf.array())
                }
            }
        }
    }

    /** What an app does when you save into the server from its "Save as" screen. */
    @Test
    fun savesRenamesAndDeletes() {
        val shareId = children(server.id).getValue("media").first
        val newUri = DocumentsContract.createDocument(ctx.contentResolver, doc(shareId), "text/plain", "From picker.txt")
        assertNotNull(newUri)
        ctx.contentResolver.openFileDescriptor(newUri!!, "w")!!.use { pfd ->
            FileOutputStream(pfd.fileDescriptor).use { it.write("saved from another app".toByteArray()) }
        }
        ctx.contentResolver.openInputStream(newUri)!!.use {
            assertEquals("saved from another app", it.readBytes().decodeToString())
        }
        val renamed = DocumentsContract.renameDocument(ctx.contentResolver, newUri, "Renamed.txt")
        assertNotNull(renamed)
        assertTrue("Renamed.txt" in children(shareId).keys)
        assertTrue(DocumentsContract.deleteDocument(ctx.contentResolver, renamed!!))
        assertTrue("Renamed.txt" !in children(shareId).keys)
    }
}
