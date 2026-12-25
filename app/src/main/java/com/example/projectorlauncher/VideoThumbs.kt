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

    private fun id(v: VideoItem, part: VideoPart?) = if (part == null) v.key else "$part ${v.key}"
    fun peek(v: VideoItem, part: VideoPart?): ImageBitmap? = cache.get(id(v, part))

    /** Shows the visible [part], or the middle while none is chosen. */
    fun load(context: Context, v: VideoItem, part: VideoPart?): ImageBitmap? {
        peek(v, part)?.let { return it }
        val visible = part ?: VideoCrop.middle(v.width, v.height)
        val size = Size(Math.round(320 / visible.w), Math.round(180 / visible.h))
        val bmp: Bitmap? = try {
            if (v.uri.scheme == "file") {
                val path = v.uri.path ?: return null
                if (Build.VERSION.SDK_INT >= 29) android.media.ThumbnailUtils.createVideoThumbnail(File(path), size, null)
                else @Suppress("DEPRECATION") android.media.ThumbnailUtils.createVideoThumbnail(path, android.provider.MediaStore.Video.Thumbnails.MINI_KIND)
            } else if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.loadThumbnail(v.uri, size, null)
            } else null
        } catch (e: Exception) { null }
        return bmp?.let { cut(it, visible) }?.asImageBitmap()?.also { cache.put(id(v, part), it) }
    }

    fun cut(b: Bitmap, part: VideoPart): Bitmap {
        if (part.whole) return b
        val w = Math.round(b.width * part.w).coerceIn(1, b.width); val h = Math.round(b.height * part.h).coerceIn(1, b.height)
        val out = Bitmap.createBitmap(b, Math.round(b.width * part.x).coerceIn(0, b.width - w), Math.round(b.height * part.y).coerceIn(0, b.height - h), w, h)
        if (out !== b) b.recycle()
        return out
    }

    /** One frame, read from the file: the visible part of it, or all of it with [whole]. Slow: never on the main thread. */
    fun frame(context: Context, key: String, full: Boolean, at: Long, whole: Boolean = false): ImageBitmap? {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(context, android.net.Uri.parse(key))
            // Half a millisecond on: positions are rounded down, and the frame before must not be nearer.
            val us = if (at <= 0L) 0L else at * 1000 + 500
            val how = if (at <= 0L) android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC else android.media.MediaMetadataRetriever.OPTION_CLOSEST
            fun meta(k: Int) = r.extractMetadata(k)?.toIntOrNull() ?: 0
            var w = meta(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH); var h = meta(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if (meta(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0) { val t = w; w = h; h = t }
            val middle = VideoCrop.middle(w, h)
            val part = if (whole) middle else VideoParts.of(context, key) ?: middle
            // Large enough for the visible part to fill the screen, but never larger than the video.
            val k = (if (w > 0 && h > 0) minOf(1f, (if (full) 1920f else 960f) / (w * part.w)) else 1f)
            val image = (if (Build.VERSION.SDK_INT >= 27 && w > 0 && h > 0) r.getScaledFrameAtTime(us, how, maxOf(1, Math.round(w * k)), maxOf(1, Math.round(h * k))) else r.getFrameAtTime(us, how)) ?: return null
            (if (whole) image else cut(image, part)).asImageBitmap()
        } catch (e: Exception) { null } finally { r.release() }
    }
}

/** The frame of a selected video [at] so many milliseconds, small for the preview in Settings or [full] size. Null while it loads or if it cannot be read. */
@Composable
fun rememberVideoFrame(key: String?, full: Boolean = false, at: Long = 0L, whole: Boolean = false): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val part = if (key == null || whole) null else VideoParts.of(context, key)
    val frame by androidx.compose.runtime.produceState<ImageBitmap?>(null, key, part) {
        value = if (key == null) null else withContext(Dispatchers.IO) { VideoThumbs.frame(context, key, full, at, whole) }
    }
    return frame
}

@Composable
fun rememberVideoThumb(v: VideoItem): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val part = VideoParts.of(context, v.key)
    var thumb by remember(v.key, part) { mutableStateOf(VideoThumbs.peek(v, part)) }
    LaunchedEffect(v.key, part) { if (thumb == null) thumb = withContext(Dispatchers.IO) { VideoThumbs.load(context, v, part) } }
    return thumb
}
