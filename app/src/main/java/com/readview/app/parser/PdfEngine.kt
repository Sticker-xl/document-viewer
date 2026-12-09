package com.readview.app.parser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.readview.app.model.SearchHit
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable

class PdfEngine(
    private val context: Context,
    private val uri: Uri
) : Closeable {

    private val renderMutex = Mutex()
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null

    private val maxCacheBytes = (Runtime.getRuntime().maxMemory() / 8L).toInt()
        .coerceIn(12 * 1024 * 1024, 48 * 1024 * 1024)

    private val bitmapCache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val pageTextCache = LruCache<Int, String>(60)

    var pageCount: Int = 0
        private set

    suspend fun open(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            close()
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IllegalStateException("Cannot open file descriptor for PDF")
            fileDescriptor = pfd
            val renderer = PdfRenderer(pfd)
            pdfRenderer = renderer
            pageCount = renderer.pageCount
            if (pageCount <= 0) {
                throw IllegalStateException("PDF contains 0 pages")
            }
            pageCount
        }
    }

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            if (pageIndex !in 0 until pageCount) return@withContext null
            val clampedWidth = targetWidthPx.coerceIn(320, 2048)
            val cacheKey = "${pageIndex}_$clampedWidth"
            bitmapCache.get(cacheKey)?.let { cached ->
                if (!cached.isRecycled) return@withContext cached
            }

            renderMutex.withLock {
                bitmapCache.get(cacheKey)?.let { cached ->
                    if (!cached.isRecycled) return@withLock cached
                }
                val renderer = pdfRenderer ?: return@withLock null
                try {
                    renderer.openPage(pageIndex).use { page ->
                        val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val width = clampedWidth
                        val height = (width * aspect).toInt().coerceIn(1, 3072)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmapCache.put(cacheKey, bitmap)
                        bitmap
                    }
                } catch (_: OutOfMemoryError) {
                    bitmapCache.evictAll()
                    System.gc()
                    null
                } catch (_: Exception) {
                    null
                }
            }
        }

    suspend fun search(query: String, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<SearchHit> =
        withContext(Dispatchers.IO) {
            val needle = query.trim()
            if (needle.isEmpty()) return@withContext emptyList()
            val hits = mutableListOf<SearchHit>()

            context.contentResolver.openInputStream(uri)?.use { stream ->
                PDDocument.load(stream).use { document ->
                    if (document.isEncrypted) return@withContext emptyList()
                    val total = document.numberOfPages
                    val stripper = PDFTextStripper()
                    for (pageNum in 1..total) {
                        val pageIdx = pageNum - 1
                        val text = pageTextCache.get(pageIdx) ?: run {
                            stripper.startPage = pageNum
                            stripper.endPage = pageNum
                            val extracted = runCatching { stripper.getText(document) }.getOrDefault("")
                            pageTextCache.put(pageIdx, extracted)
                            extracted
                        }

                        var searchStart = 0
                        while (searchStart < text.length) {
                            val matchIdx = text.indexOf(needle, startIndex = searchStart, ignoreCase = true)
                            if (matchIdx < 0) break
                            val snippetStart = (matchIdx - 32).coerceAtLeast(0)
                            val snippetEnd = (matchIdx + needle.length + 48).coerceAtMost(text.length)
                            val snippet = text.substring(snippetStart, snippetEnd)
                                .replace('\n', ' ')
                                .replace(Regex("\\s+"), " ")
                                .trim()
                            hits.add(
                                SearchHit(
                                    locationLabel = "Page $pageNum",
                                    pageIndex = pageIdx,
                                    previewSnippet = snippet
                                )
                            )
                            searchStart = matchIdx + needle.length
                            if (hits.size >= 250) break
                        }
                        onProgress(pageNum, total)
                        if (hits.size >= 250) break
                    }
                }
            }
            hits
        }

    override fun close() {
        bitmapCache.evictAll()
        pageTextCache.evictAll()
        runCatching { pdfRenderer?.close() }
        runCatching { fileDescriptor?.close() }
        pdfRenderer = null
        fileDescriptor = null
        pageCount = 0
    }
}
