package com.example.projectorlauncher

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Gallery thumbnails, loaded on demand into a 4 MB cache. */
object VideoThumbs {
    private val cache = object : LruCache<String, ImageBitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun peek(v: VideoItem): ImageBitmap? = cache.get(v.key)

    fun load(context: Context, v: VideoItem): ImageBitmap? {
        cache.get(v.key)?.let { return it }
        val size = Size(320, 180)
        val bmp: Bitmap? = try {
            if (v.uri.scheme == "file") {
                val path = v.uri.path ?: return null
                if (Build.VERSION.SDK_INT >= 29) android.media.ThumbnailUtils.createVideoThumbnail(File(path), size, null)
                else @Suppress("DEPRECATION") android.media.ThumbnailUtils.createVideoThumbnail(path, android.provider.MediaStore.Video.Thumbnails.MINI_KIND)
            } else if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.loadThumbnail(v.uri, size, null)
            } else null
        } catch (e: Exception) { null }
        return bmp?.asImageBitmap()?.also { cache.put(v.key, it) }
    }

    /** One frame, read from the file. Slow: never on the main thread. */
    fun frame(context: Context, key: String, full: Boolean, at: Long): ImageBitmap? {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(context, android.net.Uri.parse(key))
            // Half a millisecond on: positions are rounded down, and the frame before must not be nearer.
            val us = if (at <= 0L) 0L else at * 1000 + 500
            val how = if (at <= 0L) android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC else android.media.MediaMetadataRetriever.OPTION_CLOSEST
            (if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(us, how, if (full) 1920 else 960, if (full) 1080 else 540) else r.getFrameAtTime(us, how))?.asImageBitmap()
        } catch (e: Exception) { null } finally { r.release() }
    }
}

/** The frame of a selected video [at] so many milliseconds, small for the preview in Settings or [full] size. Null while it loads or if it cannot be read. */
@Composable
fun rememberVideoFrame(key: String?, full: Boolean = false, at: Long = 0L): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val frame by androidx.compose.runtime.produceState<ImageBitmap?>(null, key) {
        value = if (key == null) null else withContext(Dispatchers.IO) { VideoThumbs.frame(context, key, full, at) }
    }
    return frame
}

@Composable
fun rememberVideoThumb(v: VideoItem): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    var thumb by remember(v.key) { mutableStateOf(VideoThumbs.peek(v)) }
    LaunchedEffect(v.key) { if (thumb == null) thumb = withContext(Dispatchers.IO) { VideoThumbs.load(context, v) } }
    return thumb
}
