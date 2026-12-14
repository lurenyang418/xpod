package app.xpod.ui.video

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.core.net.toUri
import app.xpod.data.LocalVideoEntity
import app.xpod.util.runCatchingCancellable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@Composable
internal fun VideoThumbnail(
    video: LocalVideoEntity,
    modifier: Modifier,
    contentDescription: String?,
) {
  val context = LocalContext.current
  val cacheKey = videoThumbnailCacheKey(video)
  val thumbnail by
      produceState<Bitmap?>(initialValue = videoThumbnailCache.get(cacheKey), cacheKey) {
        val cached = videoThumbnailCache.get(cacheKey)
        if (cached != null) {
          value = cached
          return@produceState
        }
        value = null
        value =
            runCatchingCancellable {
                  withContext(Dispatchers.IO) {
                    loadVideoThumbnail(context, video.documentUri.toUri())
                  }
                }
                .getOrNull()
                ?.also { videoThumbnailCache.put(cacheKey, it) }
      }
  Box(
      modifier
          .clip(MaterialTheme.shapes.small)
          .background(MaterialTheme.colorScheme.secondaryContainer),
      contentAlignment = Alignment.Center,
  ) {
    if (thumbnail != null) {
      androidx.compose.foundation.Image(
          bitmap = thumbnail!!.asImageBitmap(),
          contentDescription = contentDescription,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
      )
    } else {
      Icon(
          Icons.Filled.VideoLibrary,
          contentDescription = contentDescription,
          tint = MaterialTheme.colorScheme.onSecondaryContainer,
      )
    }
  }
}

private suspend fun loadVideoThumbnail(context: Context, uri: Uri): Bitmap =
    suspendCancellableCoroutine { continuation ->
      val cancellationSignal = CancellationSignal()
      continuation.invokeOnCancellation { cancellationSignal.cancel() }
      try {
        val bitmap =
            context.contentResolver.loadThumbnail(uri, VIDEO_THUMBNAIL_SIZE, cancellationSignal)
        if (continuation.isActive) {
          continuation.resume(bitmap)
        } else {
          bitmap.recycle()
        }
      } catch (error: Throwable) {
        if (continuation.isActive) continuation.resumeWithException(error)
      }
    }

private fun videoThumbnailCacheKey(video: LocalVideoEntity): String =
    "${video.documentUri}|${video.modifiedEpochMs}|${video.fileSizeBytes}"

private val videoThumbnailCache =
    object : LruCache<String, Bitmap>(4 * 1024) {
      override fun sizeOf(key: String, value: Bitmap): Int =
          (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

private val VIDEO_THUMBNAIL_SIZE = Size(256, 144)
