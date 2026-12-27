package dev.jmx.client

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

internal data class ReaderVisibleItemBounds(
    val pageIndex: Int?,
    val offset: Int,
    val size: Int,
)

/**
 * Resolves which comic page was long-pressed in a vertical LazyColumn.
 * Calibrates touchY using [viewportStartOffset] so contentPadding/headers never shift hit testing.
 */
internal fun resolveReaderLongPressPageIndex(
    touchY: Float,
    viewportStartOffset: Int,
    visibleItems: List<ReaderVisibleItemBounds>,
    pageCount: Int,
): Int? {
    if (pageCount <= 0 || !touchY.isFinite()) return null
    val contentY = touchY.toInt() + viewportStartOffset
    val matched = visibleItems.firstOrNull { item ->
        item.size > 0 && contentY in item.offset..(item.offset + item.size)
    } ?: return null
    val pageIndex = matched.pageIndex ?: return null
    return pageIndex.takeIf { it in 0 until pageCount }
}

internal fun sanitizeReaderFileNameSegment(raw: String): String {
    val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9_-]"), "_")
        .trim('_')
    return cleaned.ifEmpty { "comic" }
}

internal fun buildSavedPageFileName(
    comicId: String,
    pageIndex: Int,
    timestampMillis: Long = System.currentTimeMillis(),
): String {
    val safeId = sanitizeReaderFileNameSegment(comicId)
    val safePage = (pageIndex + 1).coerceAtLeast(1)
    return "JM${safeId}_P${safePage}_${timestampMillis}.jpg"
}

/**
 * Saves a full-resolution restored page image to the system gallery on [Dispatchers.IO].
 *
 * CRITICAL: Never calls `recycle()` on the Bitmap returned by Coil's [ImageLoader]; only an
 * independently created ARGB_8888 copy (when the source is HARDWARE) is recycled in `finally`.
 */
internal suspend fun saveReaderPageToGallery(
    context: Context,
    imageLoader: ImageLoader,
    comicId: String,
    page: ReaderPage,
    overrideUrl: String? = null,
    explicitHostPin: Boolean = false,
): Result<String> = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    var tempCopy: Bitmap? = null
    var pendingMediaUri: Uri? = null
    val fileName = buildSavedPageFileName(comicId, page.index)
    try {
        val request = buildReaderImageRequest(
            context = appContext,
            page = page,
            retryKey = 0,
            viewportWidthPx = 0,
            overrideUrl = overrideUrl,
            explicitHostPin = explicitHostPin,
            saveOriginalFullRes = true,
            memoryCachePolicyOverride = CachePolicy.ENABLED,
        )
        val result = imageLoader.execute(request)
        if (result !is SuccessResult) {
            return@withContext Result.failure(IllegalStateException("原图下载失败，请稍后重试"))
        }
        val coilBitmap = (result.image as? BitmapImage)?.bitmap ?: result.image.toBitmap()
        val bitmapToWrite = if (coilBitmap.config == Bitmap.Config.HARDWARE) {
            coilBitmap.copy(Bitmap.Config.ARGB_8888, false).also { copy ->
                tempCopy = copy
            } ?: return@withContext Result.failure(IllegalStateException("位图转换失败"))
        } else {
            coilBitmap
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/JMComicX")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IllegalStateException("无法创建相册条目"))
            pendingMediaUri = uri
            val stream = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("无法打开相册写入流")
            val compressed = stream.use { out ->
                bitmapToWrite.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            if (!compressed) {
                throw IllegalStateException("图片压缩失败")
            }
            val finishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, finishValues, null, null)
            pendingMediaUri = null
            Result.success("已保存到相册 Pictures/JMComicX/$fileName")
        } else {
            val baseDir = appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                ?: return@withContext Result.failure(IllegalStateException("存储目录不可用"))
            val targetDir = File(baseDir, "JMComicX")
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                return@withContext Result.failure(IllegalStateException("无法创建保存目录"))
            }
            val targetFile = File(targetDir, fileName)
            try {
                FileOutputStream(targetFile).use { out ->
                    if (!bitmapToWrite.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                        throw IllegalStateException("图片压缩失败")
                    }
                    out.flush()
                }
            } catch (error: Throwable) {
                targetFile.delete()
                throw error
            }
            Result.success("已保存到 ${targetFile.absolutePath}")
        }
    } catch (cancelled: CancellationException) {
        pendingMediaUri?.let { uri ->
            withContext(NonCancellable) {
                runCatching { appContext.contentResolver.delete(uri, null, null) }
            }
        }
        throw cancelled
    } catch (_: OutOfMemoryError) {
        pendingMediaUri?.let { uri ->
            withContext(NonCancellable) {
                runCatching { appContext.contentResolver.delete(uri, null, null) }
            }
        }
        Result.failure(IllegalStateException("内存不足，保存原图失败"))
    } catch (error: Exception) {
        pendingMediaUri?.let { uri ->
            withContext(NonCancellable) {
                runCatching { appContext.contentResolver.delete(uri, null, null) }
            }
        }
        Result.failure(IllegalStateException(error.message ?: "保存图片失败"))
    } finally {
        tempCopy?.recycle()
    }
}
