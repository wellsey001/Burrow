package com.wellsey.burrow.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.media.ExifInterface
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.Options
import com.wellsey.burrow.data.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** Coil model for the thumbnail of a photo, video or song on a server. */
data class RemoteThumb(
    val serverId: String,
    val share: String,
    val path: String,
    val lastModified: Long,
    val bytes: Long,
    val px: Int = 256,
)

/**
 * Makes thumbnails for files on servers and keeps them on the phone (in Burrow's cache), so each
 * one only crosses the network once. Photos are read and shrunk; videos give a frame from about
 * a second in, read in pieces so only a little of the file is fetched; songs give their cover art.
 */
class RemoteThumbFetcher(private val data: RemoteThumb, private val options: Options) : Fetcher {

    companion object {
        /** A few at a time: enough to fill the screen quickly without swamping the server. */
        private val gate = Semaphore(3)
        private const val MAX_PHOTO_BYTES = 60L * 1024 * 1024
        private const val CACHE_LIMIT = 200L * 1024 * 1024

        fun cacheDir(context: Context) = File(context.cacheDir, "net-thumbs")

        /** Keeps the thumbnail cache under 200 MB, oldest first. */
        fun trim(context: Context) {
            val files = cacheDir(context).listFiles()?.sortedBy { it.lastModified() } ?: return
            var total = files.sumOf { it.length() }
            for (f in files) {
                if (total <= CACHE_LIMIT) break
                total -= f.length()
                f.delete()
            }
        }
    }

    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val ctx = options.context
        val key = "${data.serverId}/${data.share}/${data.path}#${data.lastModified}#${data.bytes}#${data.px}"
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        val cached = File(cacheDir(ctx), "$hash.jpg")
        BitmapFactory.decodeFile(cached.path)?.let { bmp ->
            cached.setLastModified(System.currentTimeMillis())
            return@withContext DrawableResult(BitmapDrawable(ctx.resources, bmp), isSampled = true, dataSource = DataSource.DISK)
        }
        val server = Network.server(ctx, data.serverId) ?: throw IOException("Server removed")
        val ext = data.path.substringAfterLast('.', "").lowercase()
        val bmp = gate.withPermit {
            when (Category.of(ext)) {
                Category.Images -> photo(server)
                Category.Videos -> media(server, video = true)
                Category.Audio -> media(server, video = false)
                else -> null
            }
        } ?: throw IOException("No thumbnail")
        val thumb = ThumbnailUtils.extractThumbnail(bmp, data.px, data.px)
        cached.parentFile?.mkdirs()
        runCatching { FileOutputStream(cached).use { thumb.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        DrawableResult(BitmapDrawable(ctx.resources, thumb), isSampled = true, dataSource = DataSource.NETWORK)
    }

    private suspend fun photo(server: NetServer): Bitmap? {
        if (data.bytes > MAX_PHOTO_BYTES) return null
        val bytes = Network.smb.openRandom(server, data.share, data.path, write = false, truncate = false).use { f ->
            val out = ByteArray(data.bytes.toInt())
            var got = 0
            while (got < out.size) {
                val n = f.read(out, got.toLong(), got, out.size - got)
                if (n <= 0) break
                got += n
            }
            if (got == out.size) out else out.copyOf(got)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= data.px && bounds.outHeight / (sample * 2) >= data.px) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        // Phone photos are often stored sideways with a note saying which way up they go
        val degrees = runCatching {
            when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
                ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180
                ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
                else -> 0
            }
        }.getOrDefault(0)
        if (degrees == 0) return bmp
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
    }

    private suspend fun media(server: NetServer, video: Boolean): Bitmap? {
        val file = Network.smb.openRandom(server, data.share, data.path, write = false, truncate = false)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(SmbMediaSource(file, data.bytes))
            return if (video) {
                retriever.getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, data.px * 2, data.px * 2)
                    ?: retriever.frameAtTime
            } else {
                retriever.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }
        } finally {
            runCatching { retriever.release() }
            runCatching { file.close() }
        }
    }

    class Factory : Fetcher.Factory<RemoteThumb> {
        override fun create(data: RemoteThumb, options: Options, imageLoader: ImageLoader): Fetcher =
            RemoteThumbFetcher(data, options)
    }
}

class RemoteThumbKeyer : Keyer<RemoteThumb> {
    override fun key(data: RemoteThumb, options: Options) =
        "smb:${data.serverId}/${data.share}/${data.path}#${data.lastModified}#${data.bytes}#${data.px}"
}

/** Lets Android's media reader pull just the parts of a server file it needs. */
private class SmbMediaSource(private val file: com.hierynomus.smbj.share.File, private val size: Long) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= this.size) return -1
        if (size == 0) return 0
        val n = file.read(buffer, position, offset, size)
        return if (n <= 0) -1 else n
    }

    override fun getSize(): Long = size
    override fun close() {}
}
