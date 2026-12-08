package com.neurasamu.build.galery

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.min

object MediaRepository {

    private const val PREF_NAME = "samu_custom_rooms"
    private const val KEY_ROOMS_JSON = "rooms_v2"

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

    private val docExtensions = setOf(
        "pdf", "doc", "docx", "txt", "xls", "xlsx", "ppt", "pptx", "csv", "rtf", "epub", "md"
    )

    suspend fun loadPhotos(context: Context, maxCount: Int = 1200): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val result = ArrayList<MediaItem>()
            try {
                val projection = arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.WIDTH,
                    MediaStore.Images.Media.HEIGHT,
                    MediaStore.Images.Media.ORIENTATION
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
                    val oCol = cursor.getColumnIndex(MediaStore.Images.Media.ORIENTATION)
                    while (cursor.moveToNext() && result.size < maxCount) {
                        val id = cursor.getLong(idCol)
                        val rawName = cursor.getString(nameCol) ?: "Photo $id"
                        val title = rawName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
                        var w = cursor.getInt(wCol).takeIf { it > 0 } ?: 1200
                        var h = cursor.getInt(hCol).takeIf { it > 0 } ?: 900
                        val rot = if (oCol >= 0) cursor.getInt(oCol) else 0
                        if (rot == 90 || rot == 270) {
                            val tmp = w; w = h; h = tmp
                        }
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        result.add(MediaItem(id, uri, title.ifEmpty { "Photo" }, false, w, h))
                    }
                }
            } catch (_: Throwable) {
            }
            if (result.isEmpty()) createProceduralGallery() else result
        }

    suspend fun loadVideos(context: Context, maxCount: Int = 400): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val result = ArrayList<MediaItem>()
            try {
                val cols = ArrayList<String>().apply {
                    add(MediaStore.Video.Media._ID)
                    add(MediaStore.Video.Media.DISPLAY_NAME)
                    add(MediaStore.Video.Media.WIDTH)
                    add(MediaStore.Video.Media.HEIGHT)
                    add(MediaStore.Video.Media.DURATION)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        add(MediaStore.Video.Media.ORIENTATION)
                    }
                }
                val sort = "${MediaStore.Video.Media.DATE_ADDED} DESC"
                context.contentResolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    cols.toTypedArray(),
                    null,
                    null,
                    sort
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val wCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                    val hCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val oCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.Video.Media.ORIENTATION)
                    } else -1

                    while (cursor.moveToNext() && result.size < maxCount) {
                        val id = cursor.getLong(idCol)
                        val rawName = cursor.getString(nameCol) ?: "Video $id"
                        val title = rawName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
                        var w = cursor.getInt(wCol).takeIf { it > 0 } ?: 1920
                        var h = cursor.getInt(hCol).takeIf { it > 0 } ?: 1080
                        val rot = if (oCol >= 0) cursor.getInt(oCol) else 0
                        if (rot == 90 || rot == 270) {
                            val tmp = w; w = h; h = tmp
                        }
                        val dur = cursor.getLong(durCol).coerceAtLeast(0L)
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        result.add(MediaItem(id, uri, title.ifEmpty { "Video" }, true, w, h, dur))
                    }
                }
            } catch (_: Throwable) {
            }
            result
        }

    suspend fun loadAudios(context: Context, maxCount: Int = 500): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val result = ArrayList<MediaItem>()
            try {
                val projection = arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.DURATION
                )
                val sort = "${MediaStore.Audio.Media.DATE_ADDED} DESC"
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sort
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                    val nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                    val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                    val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                    while (cursor.moveToNext() && result.size < maxCount) {
                        val id = cursor.getLong(idCol)
                        val dur = if (durCol >= 0) cursor.getLong(durCol).coerceAtLeast(0L) else 0L
                        val rawTitle = if (titleCol >= 0) cursor.getString(titleCol) else null
                        val rawName = if (nameCol >= 0) cursor.getString(nameCol) else null
                        val cleanTitle = (rawTitle?.takeIf { it.isNotBlank() && it != "<unknown>" }
                            ?: rawName?.substringBeforeLast('.')
                            ?: "Track $id").replace('_', ' ').trim()
                        val rawArtist = if (artistCol >= 0) cursor.getString(artistCol) else null
                        val cleanArtist = rawArtist?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Audio Track"
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        result.add(
                            MediaItem(
                                id = 5_000_000_000L + id,
                                uri = uri,
                                title = cleanTitle,
                                isVideo = false,
                                width = 1024,
                                height = 1024,
                                durationMs = dur,
                                proceduralIndex = -1,
                                isAudio = true,
                                artist = cleanArtist
                            )
                        )
                    }
                }
            } catch (_: Throwable) {
            }
            result
        }

    suspend fun loadDocuments(context: Context, maxCount: Int = 300): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val result = ArrayList<MediaItem>()
            try {
                val collection = MediaStore.Files.getContentUri("external")
                val projection = arrayOf(
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.MIME_TYPE,
                    MediaStore.Files.FileColumns.SIZE
                )
                val sort = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
                context.contentResolver.query(
                    collection,
                    projection,
                    null,
                    null,
                    sort
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
                    val sizeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                    while (cursor.moveToNext() && result.size < maxCount) {
                        val rawName = if (nameCol >= 0) cursor.getString(nameCol) else null
                        if (rawName.isNullOrBlank() || rawName.startsWith(".")) continue
                        val ext = rawName.substringAfterLast('.', "").lowercase()
                        if (ext !in docExtensions) continue
                        val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                        if (sizeBytes <= 0L) continue
                        val id = cursor.getLong(idCol)
                        val mime = if (mimeCol >= 0) (cursor.getString(mimeCol) ?: ext.uppercase()) else ext.uppercase()
                        val title = rawName.substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { rawName }
                        val uri = ContentUris.withAppendedId(collection, id)
                        result.add(
                            MediaItem(
                                id = 9_000_000_000L + id,
                                uri = uri,
                                title = title,
                                isVideo = false,
                                width = 850,
                                height = 1100,
                                durationMs = sizeBytes,
                                proceduralIndex = -1,
                                isAudio = false,
                                artist = ext.uppercase(),
                                isDocument = true,
                                mimeType = mime
                            )
                        )
                    }
                }
            } catch (_: Throwable) {
            }
            if (result.isEmpty()) createSampleDocuments() else result
        }

    fun createSampleDocuments(): List<MediaItem> {
        val samples = listOf(
            Triple("Project Blueprint", "PDF", "Architecture Overview"),
            Triple("Annual Notes", "DOCX", "Personal Archive"),
            Triple("Budget Sheet", "XLSX", "Financial Summary"),
            Triple("Reading List", "TXT", "Curated Library")
        )
        return samples.mapIndexed { i, (t, ext, sub) ->
            MediaItem(
                id = -(100L + i),
                uri = null,
                title = t,
                isVideo = false,
                width = 850,
                height = 1100,
                proceduralIndex = i,
                artist = ext,
                isDocument = true,
                mimeType = sub
            )
        }
    }

    fun saveCustomRooms(context: Context, rooms: List<CustomRoomFolder>) {
        try {
            val arr = JSONArray()
            for (r in rooms) {
                val obj = JSONObject()
                obj.put("id", r.id)
                obj.put("name", r.name)
                obj.put("category", r.category.name)
                val itemsArr = JSONArray()
                for (it in r.items) {
                    val io = JSONObject()
                    io.put("id", it.id)
                    io.put("uri", it.uri?.toString() ?: "")
                    io.put("title", it.title)
                    io.put("isVideo", it.isVideo)
                    io.put("isAudio", it.isAudio)
                    io.put("isDocument", it.isDocument)
                    io.put("mimeType", it.mimeType)
                    io.put("w", it.width)
                    io.put("h", it.height)
                    io.put("dur", it.durationMs)
                    io.put("artist", it.artist)
                    itemsArr.put(io)
                }
                obj.put("items", itemsArr)
                arr.put(obj)
            }
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ROOMS_JSON, arr.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }

    fun loadCustomRooms(context: Context): MutableList<CustomRoomFolder> {
        val out = mutableListOf<CustomRoomFolder>()
        try {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_ROOMS_JSON, null)
                ?: prefs.getString("rooms_v1", null)
                ?: return out
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optString("id", "room_$i")
                val name = obj.optString("name", "Room ${i + 1}")
                val cat = RoomCategory.fromName(obj.optString("category", "PHOTOS"))
                val itemsArr = obj.optJSONArray("items") ?: JSONArray()
                val list = mutableListOf<MediaItem>()
                for (j in 0 until itemsArr.length()) {
                    val io = itemsArr.getJSONObject(j)
                    val uriStr = io.optString("uri", "")
                    val uri = if (uriStr.isNotBlank()) Uri.parse(uriStr) else null
                    list.add(
                        MediaItem(
                            id = io.optLong("id", System.nanoTime()),
                            uri = uri,
                            title = io.optString("title", "Item"),
                            isVideo = io.optBoolean("isVideo", false),
                            width = io.optInt("w", 1200),
                            height = io.optInt("h", 900),
                            durationMs = io.optLong("dur", 0L),
                            proceduralIndex = -1,
                            isAudio = io.optBoolean("isAudio", false),
                            artist = io.optString("artist", ""),
                            isDocument = io.optBoolean("isDocument", false),
                            mimeType = io.optString("mimeType", "")
                        )
                    )
                }
                out.add(CustomRoomFolder(id, name, cat, list))
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun createProceduralGallery(): List<MediaItem> {
        return curatedTitles.mapIndexed { idx, name ->
            val w = when (idx % 3) {
                0 -> 1280
                1 -> 800
                else -> 1024
            }
            val h = when (idx % 3) {
                0 -> 720
                1 -> 1066
                else -> 1024
            }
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

    fun decodeWallBitmap(context: Context, item: MediaItem, maxDim: Int = 1024): Bitmap? {
        if (item.isDocument) {
            return decodeDocumentBitmap(context, item, min(maxDim, 900))
        }
        if (item.isAudio) {
            return generateAudioArt(item.title, item.artist, 512)
        }
        if (item.uri == null) {
            return generateProceduralArt(item.proceduralIndex.coerceAtLeast(0), min(maxDim, 900), item.aspectRatio)
        }
        if (item.uri.scheme?.startsWith("http", ignoreCase = true) == true) {
            return decodeHttpImage(item.uri.toString(), maxDim)
        }
        return try {
            if (item.isVideo) {
                decodeVideoPoster(context, item.uri, min(maxDim, 900))
            } else {
                decodeExactAspectImage(context, item.uri, maxDim)
            }
        } catch (_: Throwable) {
            generateProceduralArt((item.id.toInt() and 0x7FFFFFFF) % curatedTitles.size, 640, item.aspectRatio)
        }
    }

    fun decodeGridThumb(context: Context, item: MediaItem, sizePx: Int = 220): Bitmap? {
        if (item.isDocument) {
            return generateDocumentArt(item.title, item.artist.ifEmpty { "DOC" }, sizePx, sizePx)
        }
        if (item.isAudio) {
            return generateAudioArt(item.title, item.artist, sizePx)
        }
        if (item.uri == null) {
            return generateProceduralArt(item.proceduralIndex.coerceAtLeast(0), sizePx, 1f)
        }
        if (item.uri.scheme?.startsWith("http", ignoreCase = true) == true) {
            return decodeHttpImage(item.uri.toString(), sizePx)
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    return context.contentResolver.loadThumbnail(item.uri, Size(sizePx, sizePx), null)
                } catch (_: Throwable) {
                }
            }
            if (item.isVideo) {
                decodeVideoPoster(context, item.uri, sizePx)
            } else {
                decodeExactAspectImage(context, item.uri, sizePx)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun decodeHighResImage(context: Context, item: MediaItem, maxDim: Int = 2048): Bitmap? {
        if (item.isDocument) {
            return decodeDocumentBitmap(context, item, 1400)
        }
        if (item.uri == null) {
            return generateProceduralArt(item.proceduralIndex.coerceAtLeast(0), 1024, item.aspectRatio)
        }
        if (item.uri.scheme?.startsWith("http", ignoreCase = true) == true) {
            return decodeHttpImage(item.uri.toString(), maxDim)
        }
        return try {
            decodeExactAspectImage(context, item.uri, maxDim)
        } catch (_: Throwable) {
            decodeWallBitmap(context, item, 1024)
        }
    }

    private fun decodeDocumentBitmap(context: Context, item: MediaItem, maxDim: Int): Bitmap {
        val ext = item.artist.ifEmpty { "DOC" }.uppercase()
        if (item.uri != null && (ext == "PDF" || item.mimeType.contains("pdf", ignoreCase = true))) {
            try {
                context.contentResolver.openFileDescriptor(item.uri, "r")?.use { pfd ->
                    val renderer = PdfRenderer(pfd)
                    try {
                        if (renderer.pageCount > 0) {
                            val page = renderer.openPage(0)
                            try {
                                val pw = page.width.coerceAtLeast(1)
                                val ph = page.height.coerceAtLeast(1)
                                val scale = maxDim.toFloat() / max(pw, ph).toFloat()
                                val bw = max(120, (pw * scale).toInt())
                                val bh = max(120, (ph * scale).toInt())
                                val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                return bmp
                            } finally {
                                page.close()
                            }
                        }
                    } finally {
                        renderer.close()
                    }
                }
            } catch (_: Throwable) {
            }
        }
        val h = maxDim
        val w = (maxDim * 0.77f).toInt()
        return generateDocumentArt(item.title, ext, w, h)
    }

    fun generateDocumentArt(title: String, extLabel: String, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFFFBF8F1.toInt(), 0xFFEDE4D3.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF7FD6A4.toInt()
            style = Paint.Style.STROKE
            strokeWidth = max(3f, w * 0.015f)
        }
        c.drawRect(w * 0.05f, h * 0.04f, w * 0.95f, h * 0.96f, border)

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF153829.toInt()
            style = Paint.Style.FILL
        }
        c.drawRect(w * 0.14f, h * 0.12f, w * 0.46f, h * 0.22f, badgePaint)

        val extPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF7FD6A4.toInt()
            textSize = max(16f, h * 0.055f)
            isFakeBoldText = true
        }
        c.drawText(extLabel.take(5), w * 0.18f, h * 0.19f, extPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1A1D24.toInt()
            textSize = max(16f, h * 0.055f)
            isFakeBoldText = true
        }
        val clean = if (title.length > 22) title.take(21) + "…" else title
        c.drawText(clean, w * 0.14f, h * 0.36f, titlePaint)

        // Decorative document lines
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x44222630
            strokeWidth = max(2f, h * 0.012f)
        }
        for (row in 0 until 6) {
            val ly = h * (0.46f + row * 0.07f)
            val endX = if (row == 5) w * 0.58f else w * 0.85f
            c.drawLine(w * 0.14f, ly, endX, ly, linePaint)
        }
        return bmp
    }

    private fun decodeVideoPoster(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    500_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxDim,
                    maxDim
                )
            } else {
                retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            if (frame != null) scaleDown(frame, maxDim) else null
        } finally {
            try { retriever.release() } catch (_: Throwable) {}
        }
    }

    private fun decodeExactAspectImage(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = max(w, h)
                    if (longest > maxDim && longest > 0) {
                        val scale = maxDim.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            max(2, (w * scale).toInt()),
                            max(2, (h * scale).toInt())
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return decodeSampledImageLegacy(context, uri, maxDim)
    }

    private fun decodeSampledImageLegacy(context: Context, uri: Uri, maxDim: Int): Bitmap? {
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

    private fun decodeHttpImage(urlStr: String, maxDim: Int): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 6000
                doInput = true
            }
            if (conn.responseCode != 200) return null
            conn.inputStream.use { stream ->
                val raw = BitmapFactory.decodeStream(stream) ?: return null
                scaleDown(raw, maxDim)
            }
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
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

    fun generateAudioArt(title: String, artist: String, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), 0xFF140B29.toInt(), 0xFF0A1D36.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)

        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF00E5FF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = max(3f, size * 0.03f)
        }
        c.drawCircle(size * 0.5f, size * 0.44f, size * 0.25f, ring)

        val note = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF4FD8.toInt()
            textSize = size * 0.26f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText("♫", size * 0.5f, size * 0.53f, note)

        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = max(14f, size * 0.09f)
            textAlign = Paint.Align.CENTER
        }
        val shortTitle = if (title.length > 14) title.take(13) + "…" else title
        c.drawText(shortTitle, size * 0.5f, size * 0.86f, label)
        return bmp
    }

    fun generateProceduralArt(seed: Int, maxDim: Int, aspect: Float): Bitmap {
        val safeAspect = aspect.coerceIn(0.45f, 2.4f)
        val w: Int
        val h: Int
        if (safeAspect >= 1f) {
            w = maxDim
            h = max(64, (maxDim / safeAspect).toInt())
        } else {
            h = maxDim
            w = max(64, (maxDim * safeAspect).toInt())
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
