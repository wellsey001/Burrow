package com.wellsey.burrow

import android.media.MediaPlayer
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wellsey.burrow.net.NetServer
import com.wellsey.burrow.net.Network
import com.wellsey.burrow.net.ShareProvider
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Playing real video and music files from Samba (on the host, 10.0.2.2) the way Burrow streams
 * them: through the file-picker provider's seekable link.
 *  - ExoPlayer is what Burrow's own player uses.
 *  - MediaPlayer reads from a separate system process, like other player apps do.
 * The files have their index at the end (as most phone and camera videos do), so the player must
 * jump to the end and back before anything plays.
 */
@RunWith(AndroidJUnit4::class)
class StreamingTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val server = NetServer(id = "test-tower", name = "Tower", host = "10.0.2.2", username = "wellsey", password = "secret")

    @Before
    fun addServer() {
        Network.save(ctx, server)
    }

    private fun uri(name: String) = ShareProvider.uriFor(server, "media", name)

    private fun playWithExo(name: String, mime: String) {
        lateinit var p: ExoPlayer
        var error: PlaybackException? = null
        inst.runOnMainSync {
            p = ExoPlayer.Builder(ctx).build()
            p.addListener(object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) {
                    error = e
                }
            })
            p.volume = 0f
            p.setMediaItem(MediaItem.Builder().setUri(uri(name)).setMimeType(mime).build())
            p.prepare()
            p.play()
        }
        val started = SystemClock.elapsedRealtime()
        var pos = 0L
        var firstFrameAt = -1L
        while (SystemClock.elapsedRealtime() - started < 30_000) {
            Thread.sleep(200)
            inst.runOnMainSync { pos = p.currentPosition }
            if (pos > 0 && firstFrameAt < 0) firstFrameAt = SystemClock.elapsedRealtime() - started
            if (error != null || pos > 2_000) break
        }
        // Seek near the end, like dragging the progress bar
        if (error == null) {
            inst.runOnMainSync { p.seekTo(11_000) }
            val seekStart = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - seekStart < 20_000) {
                Thread.sleep(200)
                inst.runOnMainSync { pos = p.currentPosition }
                if (error != null || pos > 11_500) break
            }
            println("$name: playing after ${firstFrameAt}ms, seek took ${SystemClock.elapsedRealtime() - seekStart}ms")
        }
        inst.runOnMainSync { p.release() }
        error?.let { throw AssertionError("$name failed: ${it.errorCodeName} / ${it.cause}") }
        assertTrue("$name only got to ${pos}ms", pos > 11_500)
    }

    @Test
    fun burrowPlayerPlaysMp4() = playWithExo("clip.mp4", "video/mp4")

    @Test
    fun burrowPlayerPlaysMkv() = playWithExo("clip.mkv", "video/x-matroska")

    @Test
    fun burrowPlayerPlaysMp3() = playWithExo("song.mp3", "audio/mpeg")

    /** Android's own player, which reads the file from another process (as other apps do). */
    @Test
    fun systemPlayerPlaysMp4() {
        val mp = MediaPlayer()
        try {
            val started = SystemClock.elapsedRealtime()
            mp.setDataSource(ctx, uri("clip.mp4"))
            mp.prepare()
            println("clip.mp4 in MediaPlayer: prepared after ${SystemClock.elapsedRealtime() - started}ms")
            mp.setVolume(0f, 0f)
            mp.start()
            val t = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - t < 20_000 && mp.currentPosition < 2_000) Thread.sleep(200)
            assertTrue("MediaPlayer only got to ${mp.currentPosition}ms", mp.currentPosition >= 2_000)
        } finally {
            mp.release()
        }
    }
}
