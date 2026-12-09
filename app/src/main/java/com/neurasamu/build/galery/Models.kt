package com.neurasamu.build.galery

import android.net.Uri

enum class RoomCategory(val label: String, val icon: String, val accentColor: Int) {
    PHOTOS("Photos", "🖼", 0xFFD8AB5C.toInt()),
    VIDEOS("Videos", "🎬", 0xFF9D6BFF.toInt()),
    AUDIO("Audios", "🎵", 0xFF00E5FF.toInt()),
    DOCUMENTS("Documents", "📄", 0xFF7FD6A4.toInt()),
    OTHERS("Others (Mixed)", "📦", 0xFFFF9E6D.toInt()),
    VAULT("Secret Vault", "🔐", 0xFFFF4A5A.toInt());

    companion object {
        fun fromName(raw: String?): RoomCategory {
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PHOTOS
        }
    }
}

enum class RoomType(val title: String, val subtitle: String) {
    LOBBY("Central Lobby", "Open a gate to explore each wing"),
    PHOTOS("Photos Gallery", "Curated 3D exhibition corridor"),
    VIDEOS("Cinema Room", "Private theater with live playback"),
    AUDIO("Music Hub", "3D DJ Stage & spatial sound lounge"),
    DOCUMENTS("Documents Library", "3D reading hall & file archive"),
    APPS("App Lounge", "3D Cyber screen for YouTube, TikTok & Web Apps"),
    DRAWING("Drawing Room", "Collaborative 3D whiteboard studio"),
    GAME("Game Room", "3D Arcade Lounge · Neon Connect 4"),
    CUSTOM("Custom Room", "Your personal curated 3D wing")
}

enum class FpsTarget(val label: String, val fps: Int) {
    AUTO("Auto", 0),
    FPS_30("30 FPS", 30),
    FPS_60("60 FPS", 60),
    FPS_90("90 FPS", 90),
    FPS_120("120 FPS", 120);

    fun next(): FpsTarget {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

data class MediaItem(
    val id: Long,
    val uri: Uri?,
    val title: String,
    val isVideo: Boolean,
    val width: Int,
    val height: Int,
    val durationMs: Long = 0L,
    val proceduralIndex: Int = -1,
    val isAudio: Boolean = false,
    val artist: String = "",
    val isDocument: Boolean = false,
    val mimeType: String = ""
) {
    val aspectRatio: Float
        get() {
            if (width <= 0 || height <= 0) return 1.33f
            return (width.toFloat() / height.toFloat()).coerceIn(0.45f, 2.4f)
        }
}

data class CustomRoomFolder(
    val id: String,
    val name: String,
    val category: RoomCategory = RoomCategory.PHOTOS,
    val items: MutableList<MediaItem> = mutableListOf()
)

data class WebAppEntry(
    val name: String,
    val badge: String,
    val url: String,
    val accentColor: Int,
    val preferPortrait: Boolean = false
)
