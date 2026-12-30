package com.clickwheel.app.meta

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import com.clickwheel.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class AndroidArtwork(private val context: Context, private val http: Http) : ArtworkSource {
    private class Box(val v: Long?)
    private val memo = ConcurrentHashMap<String, Box>()

    private fun hash(bytes: ByteArray): Long? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        while (opts.outWidth / (sample * 2) >= 64 && opts.outHeight / (sample * 2) >= 64) sample *= 2
        val bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val small = Bitmap.createScaledBitmap(bm, 9, 8, true)
        val luma = IntArray(72)
        for (y in 0 until 8) for (x in 0 until 9) {
            val c = small.getPixel(x, y)
            luma[y * 9 + x] = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        }
        if (small !== bm) small.recycle()
        bm.recycle()
        return Images.dHash(luma)
    }

    override suspend fun embeddedHash(track: Track): Long? = withContext(Dispatchers.IO) {
        memo.getOrPut("t${track.id}") {
            val mmr = MediaMetadataRetriever()
            val h = try {
                mmr.setDataSource(context, track.uri)
                mmr.embeddedPicture?.let { hash(it) }
            } catch (e: Exception) {
                null
            } finally {
                runCatching { mmr.release() }
            }
            Box(h)
        }.v
    }

    override suspend fun releaseHash(releaseId: String, releaseGroupId: String?): Long? {
        memo["r$releaseId"]?.let { return it.v }
        val bytes = http.bytes("https://coverartarchive.org/release/$releaseId/front-250")
            ?: releaseGroupId?.let { http.bytes("https://coverartarchive.org/release-group/$it/front-250") }
        val h = bytes?.let { withContext(Dispatchers.Default) { runCatching { hash(it) }.getOrNull() } }
        memo["r$releaseId"] = Box(h)
        return h
    }
}
