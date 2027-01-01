package com.clickwheel.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A version of NotesPlayer on its GitHub page. */
data class Release(val version: String, val url: String, val size: Long, val sha256: String)

/** Where an update stands (Settings › Interface & About, and the main menu). */
sealed class UpdateState {
    data object None : UpdateState()
    data object Checking : UpdateState()
    data class Found(val r: Release) : UpdateState()
    /** [part]: 0..1 */
    data class Loading(val r: Release, val part: Float) : UpdateState()
}

/**
 * Updates from the public GitHub page: asks for the latest version, downloads its APK into the app's own cache and
 * checks it before Android's installer opens. Android itself refuses an APK that isn't signed with the same key.
 */
class Updater(private val app: Context, private val userAgent: String) {
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private fun get(url: String, accept: String) =
        client.newCall(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", accept).build())

    /** The latest version, or null if the page has none to offer. IOException when there's no answer. */
    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        get(API, "application/vnd.github+json").execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub answered ${r.code}")
            parse(r.body?.string().orEmpty())
        }
    }

    /** Downloads and checks it. IOException if it broke off or isn't the file GitHub says it is. */
    suspend fun download(r: Release, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(app.cacheDir, "share/update").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, "NotesPlayer-${r.version}.apk")
        try {
            get(r.url, "*/*").execute().use { res ->
                val body = res.body
                if (!res.isSuccessful || body == null) throw IOException("GitHub answered ${res.code}")
                val sha = MessageDigest.getInstance("SHA-256")
                var done = 0L
                var shown = 0
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    val inp = body.byteStream()
                    while (true) {
                        ensureActive()
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); sha.update(buf, 0, n)
                        done += n
                        if (done > r.size) throw IOException("Too long")
                        val pc = (done * 100 / r.size).toInt()
                        if (pc != shown) { shown = pc; progress(pc / 100f) }
                    }
                }
                if (done != r.size || sha.digest().joinToString("") { "%02x".format(it) } != r.sha256) throw IOException("The download is damaged")
            }
            val name = app.packageManager.getPackageArchiveInfo(f.path, 0)?.packageName
            if (name != app.packageName) throw IOException("Not NotesPlayer")
            f
        } catch (e: Throwable) { dir.deleteRecursively(); throw e }
    }

    /** An update that's been installed isn't needed any more. */
    fun tidy() { File(app.cacheDir, "share/update").deleteRecursively() }

    companion object {
        private const val PAGE = "https://github.com/paulmcevoy75/NotesPlayer-app"
        private const val API = "https://api.github.com/repos/paulmcevoy75/NotesPlayer-app/releases/latest"

        /** Only a finished version, only an APK from this app's own page, and only with its checksum. */
        fun parse(json: String): Release? {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
            val version = o.optString("tag_name").removePrefix("v")
            if (!version.matches(Regex("\\d+(\\.\\d+)*"))) return null
            val files = o.optJSONArray("assets") ?: return null
            for (i in 0 until files.length()) {
                val a = files.optJSONObject(i) ?: continue
                val url = a.optString("browser_download_url")
                val sha = a.optString("digest").removePrefix("sha256:").lowercase()
                if (url.startsWith("$PAGE/releases/download/") && url.endsWith(".apk") && sha.matches(Regex("[0-9a-f]{64}")) && a.optLong("size") > 0)
                    return Release(version, url, a.optLong("size"), sha)
            }
            return null
        }

        /** 7.10 is newer than 7.9, and 7.1.1 than 7.1. */
        fun newer(a: String, than: String): Boolean {
            val x = a.split('.').map { it.toIntOrNull() ?: 0 }
            val y = than.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}
