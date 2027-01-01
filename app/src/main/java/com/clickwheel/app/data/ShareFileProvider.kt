package com.clickwheel.app.data

import android.net.Uri
import androidx.core.content.FileProvider

/**
 * Hands shared songs to other apps as plain files ("Artist - Title.mp3"), so WhatsApp, Messages and the like
 * send the file itself, tags and cover included, instead of turning it into a voice note / audio message.
 */
class ShareFileProvider : FileProvider() {
    override fun getType(uri: Uri): String =
        when {
            uri.lastPathSegment.orEmpty().endsWith(".txt", ignoreCase = true) -> "text/plain"
            // an update on its way to Android's installer
            uri.lastPathSegment.orEmpty().endsWith(".apk", ignoreCase = true) -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
}
