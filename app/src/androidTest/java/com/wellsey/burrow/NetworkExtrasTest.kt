package com.wellsey.burrow

import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.os.Environment
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.wellsey.burrow.net.NetServer
import com.wellsey.burrow.net.Network
import com.wellsey.burrow.net.RemoteThumb
import com.wellsey.burrow.net.RemoteThumbFetcher
import com.wellsey.burrow.ui.share.SaveToActivity
import com.wellsey.burrow.work.Tasks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Thumbnails for server files, and "Save to Burrow" from another app's Share menu, on an
 * emulator against Samba on the host (10.0.2.2).
 */
@RunWith(AndroidJUnit4::class)
class NetworkExtrasTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val server = NetServer(id = "test-tower", name = "Tower", host = "10.0.2.2", username = "wellsey", password = "secret")

    @Before
    fun setUp() {
        Network.save(ctx, server)
        // Burrow normally asks for "all files" access on first launch
        inst.uiAutomation.executeShellCommand("appops set ${ctx.packageName} MANAGE_EXTERNAL_STORAGE allow").close()
    }

    private fun thumb(name: String): BitmapDrawable {
        val e = runBlocking { Network.smb.stat(server, "media", name) }!!
        val req = ImageRequest.Builder(ctx).data(RemoteThumb(server.id, "media", e.path, e.lastModified, e.size)).build()
        val result = runBlocking { ctx.imageLoader.execute(req) }
        if (result !is SuccessResult) throw AssertionError("No thumbnail for $name: ${(result as? coil.request.ErrorResult)?.throwable}")
        return result.drawable as BitmapDrawable
    }

    @Test
    fun photoThumbnail() {
        val t = System.currentTimeMillis()
        val d = thumb("photo.jpg")
        println("photo.jpg thumbnail in ${System.currentTimeMillis() - t}ms")
        assertEquals(256, d.bitmap.width)
        assertEquals(256, d.bitmap.height)
        assertTrue("thumbnail should be kept on the phone", RemoteThumbFetcher.cacheDir(ctx).listFiles().orEmpty().isNotEmpty())
    }

    @Test
    fun videoThumbnail() {
        val t = System.currentTimeMillis()
        val d = thumb("clip.mp4")
        println("clip.mp4 thumbnail in ${System.currentTimeMillis() - t}ms")
        assertEquals(256, d.bitmap.width)
    }

    @Test
    fun songCoverThumbnail() {
        assertEquals(256, thumb("song-with-cover.mp3").bitmap.width)
    }

    private fun shareText(subject: String, lastPlace: String) {
        ctx.getSharedPreferences("save_to", 0).edit().putString("last", lastPlace).commit()
        val intent = Intent(ctx, SaveToActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, "Shared from another app")
        ActivityScenario.launch<SaveToActivity>(intent).use {
            compose.onNodeWithText("Save to last place").performClick()
            compose.waitForIdle()
        }
    }

    @Test
    fun shareMenuSavesToServer() {
        shareText("to-server", "server|${server.id}|backup|")
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline && !runBlocking { Network.smb.exists(server, "backup", "to-server.txt") }) Thread.sleep(300)
        while (Tasks.network.busy && System.currentTimeMillis() < deadline) Thread.sleep(200)
        assertTrue("to-server.txt should be on the server", runBlocking { Network.smb.exists(server, "backup", "to-server.txt") })
        assertEquals(runBlocking { Network.smb.stat(server, "backup", "to-server.txt") }!!.size, "Shared from another app".length.toLong())
    }

    @Test
    fun shareMenuSavesToPhone() {
        val dl = File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS)
        File(dl, "to-phone.txt").delete()
        shareText("to-phone", "phone|${dl.path}")
        val f = File(dl, "to-phone.txt")
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && !f.exists()) Thread.sleep(200)
        assertEquals("Shared from another app", f.readText())
    }
}
