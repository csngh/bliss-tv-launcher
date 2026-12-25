package com.example.projectorlauncher

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object Wallpapers {
    class Preset(val id: String, val name: String, val colors: List<Color>) {
        val brush get() = Brush.linearGradient(colors)
    }

    val presets = listOf(
        Preset("midnight", "Midnight", listOf(Color(0xFF0E1426), Color(0xFF1B2A55), Color(0xFF0A0F1C))),
        Preset("aurora", "Aurora", listOf(Color(0xFF07121F), Color(0xFF0F6B63), Color(0xFF3B1F5B))),
        Preset("sunset", "Sunset", listOf(Color(0xFF1B1030), Color(0xFF8A2F5E), Color(0xFFE8794F))),
        Preset("ocean", "Ocean", listOf(Color(0xFF031321), Color(0xFF0B5C8F), Color(0xFF5FC8E6))),
        Preset("graphite", "Graphite", listOf(Color(0xFF101114), Color(0xFF2A2D35), Color(0xFF0A0B0D))),
    )
    const val DEFAULT = "preset:midnight"

    private val EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

    /** Images the user copies here (adb push or a file manager) show up in the Wallpaper settings. */
    fun dir(context: Context): File? = context.getExternalFilesDir("wallpapers")?.also { it.mkdirs() }

    fun files(context: Context): List<File> =
        dir(context)?.listFiles { f -> f.isFile && f.extension.lowercase() in EXTENSIONS }?.sortedBy { it.name.lowercase() }.orEmpty()

    /** Copies a picture the user picked into the wallpaper folder and returns its key, or null when it is not a readable picture. */
    fun add(context: Context, uri: android.net.Uri): String? {
        val dir = dir(context) ?: return null
        val tmp = File(dir, "adding.tmp")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.path, bounds)
            val ext = when (bounds.outMimeType) { "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; else -> return null }
            val shown = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            // Only the plain name is used, never a path, and an existing picture is not replaced.
            val base = (shown ?: "Picture").substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(60).ifEmpty { "Picture" }
            val target = generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$base.$ext" else "$base $it.$ext") }.first { !it.exists() }
            if (tmp.renameTo(target)) "file:${target.name}" else null
        } catch (e: Exception) {
            null
        } finally {
            tmp.delete()
        }
    }

    fun preset(key: String): Preset = presets.firstOrNull { key == "preset:${it.id}" } ?: presets.first()

    /** How a photo has to be turned or mirrored to stand upright, from the tag that cameras write. */
    private fun upright(file: File): android.graphics.Matrix? = runCatching {
        android.graphics.Matrix().apply {
            when (android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                2 -> setScale(-1f, 1f)
                3 -> setRotate(180f)
                4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }
                6 -> setRotate(90f)
                7 -> { setRotate(270f); postScale(-1f, 1f) }
                8 -> setRotate(270f)
            }
        }.takeIf { !it.isIdentity }
    }.getOrNull()

    /** Decodes at roughly screen size so a 4K photo does not cost 30 MB of heap. */
    fun load(file: File, maxWidth: Int = 1920, lowMem: Boolean = false): ImageBitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val turn = upright(file)
        // On its side, the height of the file is the width on the wall.
        val width = if (turn != null && FloatArray(9).also(turn::getValues)[android.graphics.Matrix.MSCALE_X] == 0f) bounds.outHeight else bounds.outWidth
        var sample = 1
        while (width / (sample * 2) >= maxWidth) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            if (lowMem) inPreferredConfig = android.graphics.Bitmap.Config.RGB_565   // half the memory
        })?.let { b -> if (turn == null) b else android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, turn, true).also { if (it !== b) b.recycle() } }?.asImageBitmap()
    } catch (e: Throwable) {
        null
    }
}

/** The picture on screen, so that a second layer of it shows at once and costs nothing. */
private var onScreen: Pair<String, java.lang.ref.WeakReference<ImageBitmap>>? = null

/** Full-screen wallpaper: the chosen image, or the preset gradient underneath (also shown if the image is missing). */
@Composable
fun WallpaperLayer(key: String, modifier: Modifier = Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val resumed = rememberIsResumed()
    val low = remember { LowMem.isLow(context) }
    // On small devices the decoded picture (about 8 MB) is released the moment another app covers the launcher.
    val wanted = key.startsWith("file:") && (resumed || !low)
    val image by produceState(onScreen?.takeIf { wanted && it.first == key }?.second?.get(), key, wanted) {
        value = if (!wanted) null else onScreen?.takeIf { it.first == key }?.second?.get()
            ?: withContext(Dispatchers.IO) { Wallpapers.dir(context)?.let { Wallpapers.load(File(it, key.removePrefix("file:")), lowMem = low) } }
                ?.also { onScreen = key to java.lang.ref.WeakReference(it) }
    }
    Box(modifier.background(Wallpapers.preset(key).brush)) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

private val pictureThumbs = object : android.util.LruCache<String, ImageBitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/** A small copy of a wallpaper picture for the gallery. */
@Composable
fun rememberPictureThumb(file: File): ImageBitmap? {
    val key = "${file.path}#${file.lastModified()}"
    val thumb by produceState(pictureThumbs.get(key), key) {
        if (value == null) value = withContext(Dispatchers.IO) { Wallpapers.load(file, maxWidth = 320, lowMem = true) }?.also { pictureThumbs.put(key, it) }
    }
    return thumb
}
