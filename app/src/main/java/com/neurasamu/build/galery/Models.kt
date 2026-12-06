package com.neurasamu.build.galery

import android.net.Uri

enum class RoomType(val title: String, val subtitle: String) {
    LOBBY("Central Lobby", "Open a gate to explore each wing"),
    PHOTOS("Photos Gallery", "Curated 3D exhibition corridor"),
    VIDEOS("Cinema Room", "Private theater with live playback"),
    AUDIO("Music Hub", "3D DJ Stage & spatial sound lounge"),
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
    val artist: String = ""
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
    val items: MutableList<MediaItem> = mutableListOf()
)
