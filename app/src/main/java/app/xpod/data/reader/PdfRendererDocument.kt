package app.xpod.data.reader

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.core.graphics.createBitmap
import java.io.Closeable

class PdfRendererDocument
private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
) : Closeable {
  private val lock = Any()
  private var closed = false
  val pageCount: Int = renderer.pageCount
  private val pageSizes = arrayOfNulls<PageSize>(pageCount)
  private val bitmapCache =
      object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
      }

  fun render(pageIndex: Int, widthPx: Int, heightPx: Int): Bitmap? =
      synchronized(lock) {
        if (closed) return null
        val target = targetSizeLocked(pageIndex, widthPx, heightPx)
        val key = "${target.pageIndex}:${target.width}x${target.height}"
        bitmapCache.get(key)?.let {
          return it
        }
        val bitmap = createBitmap(target.width, target.height)
        renderer.openPage(target.pageIndex).use { page ->
          page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
        bitmapCache.put(key, bitmap)
        bitmap
      }

  override fun close() {
    synchronized(lock) {
      if (closed) return
      closed = true
      bitmapCache.evictAll()
      try {
        renderer.close()
      } finally {
        descriptor.close()
      }
    }
  }

  private fun targetSizeLocked(pageIndex: Int, widthPx: Int, heightPx: Int): TargetSize {
    require(pageCount > 0) { "PDF has no pages" }
    val validPage = pageIndex.coerceIn(0, pageCount - 1)
    val requestedWidth = widthPx.coerceAtLeast(1)
    val requestedHeight = heightPx.coerceAtLeast(1)
    val page = pageSizeLocked(validPage)
    val fitScale =
        minOf(
            requestedWidth.toFloat() / page.width.toFloat(),
            requestedHeight.toFloat() / page.height.toFloat(),
        )
    val baseWidth = (page.width * fitScale).toInt().coerceAtLeast(1)
    val baseHeight = (page.height * fitScale).toInt().coerceAtLeast(1)
    val scale =
        minOf(
            1f,
            MAX_PAGE_WIDTH_PX.toFloat() / baseWidth,
            MAX_PAGE_HEIGHT_PX.toFloat() / baseHeight,
            kotlin.math.sqrt(
                MAX_PAGE_PIXELS.toFloat() / (baseWidth.toFloat() * baseHeight.toFloat())
            ),
        )
    return TargetSize(
        pageIndex = validPage,
        width = (baseWidth * scale).toInt().coerceAtLeast(1),
        height = (baseHeight * scale).toInt().coerceAtLeast(1),
    )
  }

  private fun pageSizeLocked(pageIndex: Int): PageSize {
    pageSizes[pageIndex]?.let {
      return it
    }
    return renderer
        .openPage(pageIndex)
        .use { page ->
          PageSize(page.width, page.height)
        }
        .also { pageSizes[pageIndex] = it }
  }

  private data class TargetSize(val pageIndex: Int, val width: Int, val height: Int)

  private data class PageSize(val width: Int, val height: Int)

  companion object {
    private const val MAX_PAGE_WIDTH_PX = 4096
    private const val MAX_PAGE_HEIGHT_PX = 4096
    private const val MAX_PAGE_PIXELS = MAX_PAGE_WIDTH_PX * MAX_PAGE_HEIGHT_PX
    private const val MAX_CACHE_BYTES = 80 * 1024 * 1024

    fun open(descriptor: ParcelFileDescriptor): PdfRendererDocument =
        runCatching { PdfRendererDocument(descriptor, PdfRenderer(descriptor)) }
            .getOrElse {
              descriptor.close()
              throw it
            }
  }
}
