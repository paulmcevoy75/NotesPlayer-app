package com.clickwheel.app.meta

import com.clickwheel.app.model.Track

/** Gives perceptual hashes of cover images, so the art already in your files can confirm an album. */
interface ArtworkSource {
    /** Hash of the picture embedded in the file, if it has one. */
    suspend fun embeddedHash(track: Track): Long?

    /** Hash of a release's front cover from the Cover Art Archive. */
    suspend fun releaseHash(releaseId: String, releaseGroupId: String?): Long?
}

/** 64-bit difference hash: robust to resizing, recompression and small colour changes. */
object Images {
    /** @param luma 9x8 grayscale pixels, row-major (9 wide). */
    fun dHash(luma: IntArray): Long {
        var h = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (luma[y * 9 + x] > luma[y * 9 + x + 1]) h = h or (1L shl bit)
            bit++
        }
        return h
    }

    /** Number of differing bits; 0–10 means "same picture" for album covers. */
    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}
