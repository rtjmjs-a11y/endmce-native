package com.endmce.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.endmce.app.core.ArchiveFs
import com.endmce.app.core.PrivilegedFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.max

/**
 * Small thumbnails for image/video rows in the file tree.
 * Layers: in-memory LRU (android.graphics.Bitmap) → disk cache (cacheDir/thumbs)
 * → decode (image downsample / first video frame via MediaMetadataRetriever).
 * Supports plain files, Android/data (PrivilegedFs) and archive entries (ArchiveFs).
 */
object MediaThumbnails {
    private val lock = Any()
    private val memory = object : LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 240
    }

    fun cached(key: String): Bitmap? = synchronized(lock) { memory[key] }

    /** Drop every cached thumbnail (memory + disk) belonging to [path]. */
    fun invalidate(ctx: Context, path: String) {
        val memPrefix = "$path|"
        synchronized(lock) {
            val it = memory.keys.iterator()
            while (it.hasNext()) {
                if (it.next().startsWith(memPrefix)) it.remove()
            }
        }
        try {
            val dir = File(ctx.cacheDir, "thumbs")
            val pfx = hash(path) + "-"
            dir.listFiles()?.forEach { f ->
                if (f.name.startsWith(pfx)) f.delete()
            }
        } catch (_: Throwable) {
        }
    }

    fun load(ctx: Context, path: String, name: String, isVideo: Boolean, keyExtra: String): Bitmap? {
        val key = "$path|$keyExtra|$isVideo"
        cached(key)?.let { return it }
        val diskDir = File(ctx.cacheDir, "thumbs")
        // Path-hash prefix lets invalidate() remove every cached version of one file.
        val disk = File(diskDir, hash(path) + "-" + hash("$keyExtra|$isVideo") + ".png")
        if (disk.isFile) {
            val b = try {
                BitmapFactory.decodeFile(disk.absolutePath)
            } catch (t: Throwable) {
                null
            }
            if (b != null) {
                synchronized(lock) { memory[key] = b }
                return b
            }
        }
        val bmp = try {
            decode(ctx, path, name, isVideo, disk)
        } catch (t: Throwable) {
            null
        } ?: return null
        synchronized(lock) { memory[key] = bmp }
        return bmp
    }

    private fun decode(ctx: Context, path: String, name: String, isVideo: Boolean, disk: File): Bitmap? {
        var tempFile: File? = null
        val direct = try {
            if (!ArchiveFs.isVirtual(path)) {
                val f = File(path)
                if (f.isFile) f else null
            } else {
                null
            }
        } catch (t: Throwable) {
            null
        }
        var filePath = direct?.absolutePath
        if (filePath == null) {
            val bytes = try {
                when {
                    ArchiveFs.isVirtual(path) -> ArchiveFs.read(path)
                    PrivilegedFs.isRestricted(path) -> if (PrivilegedFs.mode() == null) null else PrivilegedFs.readBytes(path)
                    else -> File(path).readBytes()
                }
            } catch (t: Throwable) {
                null
            } ?: return null
            if (!isVideo) return decodeImageBytesScaled(bytes, 192)
            val dir = File(ctx.cacheDir, "thumb_src").apply { mkdirs() }
            val ext = name.substringAfterLast('.', "mp4")
            val tmp = File(dir, "v_${System.nanoTime()}.$ext")
            tmp.writeBytes(bytes)
            tempFile = tmp
            filePath = tmp.absolutePath
        }
        try {
            val bmp = if (isVideo) decodeVideoFrame(filePath) else decodeImageFileScaled(filePath, 192)
            if (bmp != null) {
                try {
                    disk.parentFile?.mkdirs()
                    val tmp = File(disk.parentFile, disk.name + ".tmp")
                    tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    if (disk.exists()) disk.delete()
                    if (!tmp.renameTo(disk)) {
                        tmp.copyTo(disk, overwrite = true)
                        tmp.delete()
                    }
                } catch (t: Throwable) {
                }
            }
            return bmp
        } finally {
            try {
                tempFile?.delete()
            } catch (t: Throwable) {
            }
        }
    }

    private fun decodeImageFileScaled(path: String, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val maxOriginal = max(bounds.outWidth, bounds.outHeight)
        while (maxOriginal / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
        return scaleDown(bmp, maxDim)
    }

    private fun decodeImageBytesScaled(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val maxOriginal = max(bounds.outWidth, bounds.outHeight)
        while (maxOriginal / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return scaleDown(bmp, maxDim)
    }

    private fun decodeVideoFrame(path: String): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(path)
            var frame = mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (frame == null) frame = mmr.getFrameAtTime(-1)
            if (frame == null) frame = mmr.frameAtTime
            if (frame != null) scaleDown(frame, 192) else null
        } catch (t: Throwable) {
            null
        } finally {
            try {
                mmr.release()
            } catch (t: Throwable) {
            }
        }
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val m = max(w, h)
        if (m <= maxDim || m <= 0) return src
        val scale = maxDim.toFloat() / m
        val nw = (w * scale).toInt().coerceAtLeast(1)
        val nh = (h * scale).toInt().coerceAtLeast(1)
        val out = try {
            Bitmap.createScaledBitmap(src, nw, nh, true)
        } catch (t: Throwable) {
            src
        }
        if (out !== src) src.recycle()
        return out
    }

    private fun hash(s: String): String = try {
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    } catch (t: Throwable) {
        s.hashCode().toString()
    }
}

/** 32dp icon-slot thumbnail: image preview or first video frame, with a fallback badge. */
@Composable
fun MediaThumbIcon(
    path: String,
    name: String,
    isVideo: Boolean,
    modifier: Modifier = Modifier,
    refreshToken: Int = 0,
) {
    val ctx = LocalContext.current
    val keyExtra = remember(path, refreshToken) {
        val base = try {
            if (ArchiveFs.isVirtual(path)) {
                val a = File(ArchiveFs.archiveOf(path))
                "${a.length()}:${a.lastModified()}"
            } else {
                val f = File(path)
                "${f.length()}:${f.lastModified()}"
            }
        } catch (t: Throwable) {
            "0"
        }
        // refreshToken (AppState.mediaReload) is part of the key: restoring a .bak
        // within the same second can keep both length and mtime identical.
        "$base:$refreshToken"
    }
    val cacheKey = "$path|$keyExtra|$isVideo"
    var bmp by remember(cacheKey) { mutableStateOf(MediaThumbnails.cached(cacheKey)) }
    LaunchedEffect(cacheKey) {
        if (bmp == null) {
            bmp = withContext(Dispatchers.IO) {
                MediaThumbnails.load(ctx, path, name, isVideo, keyExtra)
            }
        }
    }
    val b = bmp
    val fallback = remember(name) { fileTypeInfo(name) }
    Box(
        modifier = modifier
            .softBottomShadow(ShapeMedium, elevation = 4.dp)
            .clip(ShapeMedium)
            .background(if (b != null) Palette.PanelHi else fallback.color.copy(alpha = 0.16f))
            .then(if (b != null) Modifier.border(1.dp, Palette.Line, ShapeMedium) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(ShapeMedium),
            )
        } else {
            // Loading / undecodable media keeps the category glyph (image / video)
            // instead of a text label.
            FlatIcon(fallback.icon, fallback.color, Modifier.size(18.dp))
        }
        if (isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(Color(0xB0000000)),
                contentAlignment = Alignment.Center,
            ) {
                FlatIcon(IconKind.Play, Palette.TextHi, Modifier.size(7.dp))
            }
        }
    }
}
