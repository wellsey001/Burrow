package com.wellsey.burrow.ui.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.ErrorMessageProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * Burrow's own player for videos and music on a server. It reads straight from the share (through
 * Burrow's file-picker provider), so playback starts at once and skipping around works, and it
 * shows buffering and any error instead of leaving you guessing. "Open with" hands the same file
 * to another player app.
 */
class PlayerActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_MIME = "mime"
        private const val STATE_POSITION = "position"

        fun intent(context: Context, uri: Uri, mime: String, title: String): Intent =
            Intent(context, PlayerActivity::class.java)
                .setDataAndType(uri, mime)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_MIME, mime)
    }

    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private var resumeAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: run { finish(); return }
        val mime = intent.getStringExtra(EXTRA_MIME) ?: "video/*"
        val title = intent.getStringExtra(EXTRA_TITLE) ?: uri.lastPathSegment ?: ""
        resumeAt = savedInstanceState?.getLong(STATE_POSITION) ?: 0L

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        view = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setShowNextButton(false)
            setShowPreviousButton(false)
            setErrorMessageProvider(ErrorMessageProvider<PlaybackException> { e -> android.util.Pair.create(0, explain(e)) })
            keepScreenOn = true
        }

        val titleView = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 16f
            maxLines = 1
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            setPadding(dp(16), dp(20), dp(64), dp(8))
        }
        val openWith = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_share)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Open in another app"
            setOnClickListener { openElsewhere(uri, mime) }
        }
        view.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                titleView.visibility = visibility
                openWith.visibility = visibility
            }
        )

        setContentView(
            FrameLayout(this).apply {
                addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(titleView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
                addView(
                    openWith,
                    FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(12), dp(8), 0) },
                )
            }
        )

        val exo = ExoPlayer.Builder(this).build().also { player = it }
        view.player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                view.showController()
            }
        })
        exo.setMediaItem(
            MediaItem.Builder()
                .setUri(uri)
                .setMimeType(mime)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                .build()
        )
        exo.prepare()
        if (resumeAt > 0) exo.seekTo(resumeAt)
        exo.playWhenReady = true
    }

    private fun openElsewhere(uri: Uri, mime: String) {
        player?.pause()
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(view, "Open with"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No other app can open this", Toast.LENGTH_SHORT).show()
        }
    }

    private fun explain(e: PlaybackException): String {
        val cause = generateSequence(e as Throwable) { it.cause }.joinToString(" ") { it.message.orEmpty() }
        return when {
            e.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
                "This phone can't play this video format. Try \"Open in another app\" (top right)."
            e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
                "This file type isn't supported here. Try \"Open in another app\" (top right)."
            e.errorCode in 2000..2999 -> "Couldn't read the file from the server. Check you're on the same Wi-Fi. ($cause)"
            else -> "Couldn't play this: ${e.errorCodeName}"
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let { outState.putLong(STATE_POSITION, it.currentPosition) }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}
