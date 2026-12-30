package com.clickwheel.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A PDF you attached to an artist or an album (a booklet, a book, an article…), kept in the app. */
data class AttachedPdf(val id: String, val name: String, val owner: String, val addedAt: Long)

/**
 * PDFs attached to artists and albums. Each is copied into the app (so it keeps working if the original is moved
 * or was on Drive) and shown page by page on the screen. [owner] is "artist:<name>" or "album:<library album key>".
 * The Genius of Django booklet, once added, belongs to every album of that box set ("set:geniusofdjango").
 */
class AttachedPdfs(private val context: Context) {
    private val dir = File(context.filesDir, "pdfs")
    private val index = File(dir, "index.json")
    private val list = ArrayList<AttachedPdf>()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    init {
        runCatching {
            val a = JSONArray(index.readText())
            for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                list += AttachedPdf(o.getString("id"), o.optString("name"), o.optString("owner"), o.optLong("added"))
            }
        }
    }

    fun file(p: AttachedPdf) = File(dir, "${p.id}.pdf")

    @Synchronized fun of(owner: String): List<AttachedPdf> = list.filter { it.owner == owner && file(it).exists() }

    @Synchronized fun byId(id: String): AttachedPdf? = list.firstOrNull { it.id == id }

    /** Copies the PDF in and attaches it to [owner]. Returns it, or null if it couldn't be read. */
    @Synchronized
    fun attach(owner: String, uri: Uri, name: String): AttachedPdf? {
        dir.mkdirs()
        val p = AttachedPdf(UUID.randomUUID().toString(), name, owner, System.currentTimeMillis())
        return try {
            context.contentResolver.openInputStream(uri)!!.use { input -> file(p).outputStream().use { input.copyTo(it) } }
            // make sure it really is a PDF the phone can show
            ParcelFileDescriptor.open(file(p), ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { require(it.pageCount > 0) } }
            // the same PDF added again replaces the old copy
            list.filter { it.owner == owner && it.name == name }.forEach { file(it).delete() }
            list.removeAll { it.owner == owner && it.name == name }
            list += p
            save()
            p
        } catch (e: Exception) {
            file(p).delete()
            null
        }
    }

    @Synchronized
    fun remove(id: String) {
        list.firstOrNull { it.id == id }?.let { file(it).delete() }
        list.removeAll { it.id == id }
        save()
    }

    private fun save() {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("owner", it.owner).put("added", it.addedAt)) }
        runCatching { index.writeText(a.toString()) }
        _version.value = _version.value + 1
    }

    companion object {
        fun artistOwner(artist: String) = "artist:" + com.clickwheel.app.meta.Text.norm(artist)
        fun albumOwner(albumKey: String) = "album:$albumKey"
        const val DJANGO_SET = "set:geniusofdjango"

        /** Draws one page of the PDF, [width] pixels wide, on white. */
        fun renderPage(file: File, page: Int, width: Int): Bitmap? = runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r ->
                    r.openPage(page).use { pg ->
                        val w = width.coerceIn(200, 2400)
                        val h = (w.toFloat() * pg.height / pg.width).toInt().coerceAtLeast(1)
                        val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bm.eraseColor(Color.WHITE)
                        pg.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bm
                    }
                }
            }
        }.getOrNull()

        fun pageCount(file: File): Int = runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }
        }.getOrDefault(0)
    }
}
