package com.clickwheel.app.data

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper

/** The text of a PDF, page by page, read on the phone (no internet). */
object PdfText {
    @Volatile private var ready = false

    /** Null if it can't be read (or has more than [maxPages] pages); [firstPages] limits it to the first few. */
    fun pages(c: Context, bytes: ByteArray, firstPages: Int = Int.MAX_VALUE, maxPages: Int = 200): List<String>? = runCatching {
        if (!ready) { PDFBoxResourceLoader.init(c.applicationContext); ready = true }
        PDDocument.load(bytes).use { doc ->
            if (doc.numberOfPages > maxPages) return@use null
            val strip = PDFTextStripper()
            (1..minOf(doc.numberOfPages, firstPages)).map { p ->
                strip.startPage = p; strip.endPage = p
                strip.getText(doc)
            }
        }
    }.getOrNull()
}
