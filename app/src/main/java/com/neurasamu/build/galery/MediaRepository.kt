package com.neurasamu.build.galery

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

object MediaRepository {

    private val curatedTitles = listOf(
        "Aurora Horizon",
        "Solar Geometry",
        "Obsidian Tide",
        "Golden Meridian",
        "Velvet Prism",
        "Midnight Bloom",
        "Amber Silence",
        "Azure Drift",
        "Crimson Study",
        "Kinetic Echo",
        "Lunar Glass",
        "Nocturne IV"
    )

    suspend fun loadPhotos(context: Context, maxCount: Int = 1200): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val result = ArrayList<MediaItem>()
            try {
                val projection = arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.WIDTH,
                    MediaStore.Images.Media.HEIGHT
                )
                val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
                context.contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sort
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                    val wCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                    val hCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                    while (cursor.moveToNext() && result.size < maxCount) {
                        val id = cursor.getLong(idCol)
                        val rawName = cursor.getString(nameCol) ?: "Photo $id"
                        val title = rawName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
                        val w = cursor.getInt(wCol).takeIf { it > 0 } ?: 1200
                        val h = cursor.getInt(hCol).takeIf { it > 0 } ?: 900
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        result.add(MediaItem(id, uri, title.ifEmpty { "Photo" }, false, w, h))
                    }
                }
            } catch (_: Throwable) {
                // Safe fallback handled below
            }
            if (result.isEmpty()) createProceduralGallery() else result
        }

    suspend fun loadVideos(context: Context, maxCount: Int = 400): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val result = ArrayList<MediaItem>()
            try {
                val projection = arrayOf(
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.WIDTH,
                    MediaStore.Video.Media.HEIGHT,
                    MediaStore.Video.Media.DURATION
                )
                val sort = "${MediaStore.Video.Media.DATE_ADDED} DESC"
                context.contentResolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sort
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val wCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                    val hCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    while (cursor.moveToNext() && result.size < maxCount) {
                        val id = cursor.getLong(idCol)
                        val rawName = cursor.getString(nameCol) ?: "Video $id"
                        val title = rawName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
                        val w = cursor.getInt(wCol).takeIf { it > 0 } ?: 1920
                        val h = cursor.getInt(hCol).takeIf { it > 0 } ?: 1080
                        val dur = cursor.getLong(durCol).coerceAtLeast(0L)
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        result.add(MediaItem(id, uri, title.ifEmpty { "Video" }, true, w, h, dur))
                    }
                }
            } catch (_: Throwable) {
                // Ignore if permission not granted yet
            }
            result
        }

    fun createProceduralGallery(): List<MediaItem> {
        return curatedTitles.mapIndexed { idx, name ->
            val w = if (idx % 3 == 1) 768 else 1024
            val h = if (idx % 3 == 1) 1024 else if (idx % 3 == 2) 1024 else 768
            MediaItem(
                id = -(idx + 1L),
                uri = null,
                title = name,
                isVideo = false,
                width = w,
                height = h,
                proceduralIndex = idx
            )
        }
    }

    fun decodeWallBitmap(context: Context, item: MediaItem, maxDim: Int = 512): Bitmap? {
        if (item.uri == null) {
            return generateProceduralArt(item.proceduralIndex.coerceAtLeast(0), maxDim, item.aspectRatio)
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    return context.contentResolver.loadThumbnail(item.uri, Size(maxDim, maxDim), null)
                } catch (_: Throwable) {
                    // Fall through to manual decode
                }
            }
            if (item.isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, item.uri)
                    val frame = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (frame != null) scaleDown(frame, maxDim) else null
                } finally {
                    try { retriever.release() } catch (_: Throwable) {}
                }
            } else {
                decodeSampledImage(context, item.uri, maxDim)
            }
        } catch (_: Throwable) {
            generateProceduralArt((item.id.toInt() and 0x7FFFFFFF) % curatedTitles.size, maxDim, item.aspectRatio)
        }
    }

    fun decodeHighResImage(context: Context, item: MediaItem, maxDim: Int = 1600): Bitmap? {
        if (item.uri == null) {
            return generateProceduralArt(item.proceduralIndex.coerceAtLeast(0), 1024, item.aspectRatio)
        }
        return try {
            decodeSampledImage(context, item.uri, maxDim)
        } catch (_: Throwable) {
            decodeWallBitmap(context, item, 768)
        }
    }

    private fun decodeSampledImage(context: Context, uri: android.net.Uri, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (max(w / sample, h / sample) > maxDim * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null
        return scaleDown(raw, maxDim)
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = max(w, h)
        if (longest <= maxDim) return src
        val ratio = maxDim.toFloat() / longest.toFloat()
        val nw = max(2, (w * ratio).toInt())
        val nh = max(2, (h * ratio).toInt())
        val scaled = Bitmap.createScaledBitmap(src, nw, nh, true)
        if (scaled !== src) src.recycle()
        return scaled
    }

    fun generateProceduralArt(seed: Int, maxDim: Int, aspect: Float): Bitmap {
        val w: Int
        val h: Int
        if (aspect >= 1f) {
            w = maxDim
            h = max(64, (maxDim / aspect).toInt())
        } else {
            h = maxDim
            w = max(64, (maxDim * aspect).toInt())
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val palettes = arrayOf(
            intArrayOf(0xFF0A1024.toInt(), 0xFF1E3A5F.toInt(), 0xFFD8AB5C.toInt(), 0xFF4CC9F0.toInt()),
            intArrayOf(0xFF1A0F14.toInt(), 0xFF6B2D38.toInt(), 0xFFE07A5F.toInt(), 0xFFF2CC8F.toInt()),
            intArrayOf(0xFF0D1418.toInt(), 0xFF1B4332.toInt(), 0xFF52B788.toInt(), 0xFFD8F3DC.toInt()),
            intArrayOf(0xFF120D21.toInt(), 0xFF3C096C.toInt(), 0xFF9D4EDD.toInt(), 0xFFFFB703.toInt()),
            intArrayOf(0xFF181410.toInt(), 0xFF4A3728.toInt(), 0xFFC9A25E.toInt(), 0xFFF4EFE4.toInt()),
            intArrayOf(0xFF090C15.toInt(), 0xFF1D3557.toInt(), 0xFFE63946.toInt(), 0xFFF1FAEE.toInt())
        )
        val pal = palettes[seed % palettes.size]
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), pal[0], pal[1], Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 4) {
            val cx = w * (0.2f + ((seed * 37 + i * 29) % 60) / 100f)
            val cy = h * (0.2f + ((seed * 53 + i * 41) % 60) / 100f)
            val r = min(w, h) * (0.28f + (i % 3) * 0.14f)
            val col = pal[2 + (i % 2)]
            val transparent = Color.argb(0, Color.red(col), Color.green(col), Color.blue(col))
            orbPaint.shader = RadialGradient(cx, cy, r, col, transparent, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, orbPaint)
        }

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 240, 210, 145)
            style = Paint.Style.STROKE
            strokeWidth = max(2f, min(w, h) * 0.008f)
        }
        c.drawCircle(w * 0.5f, h * 0.5f, min(w, h) * 0.30f, linePaint)
        c.drawRect(w * 0.06f, h * 0.06f, w * 0.94f, h * 0.94f, linePaint)
        return bmp
    }
}
