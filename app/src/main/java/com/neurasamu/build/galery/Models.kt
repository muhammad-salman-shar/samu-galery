package com.neurasamu.build.galery

import android.net.Uri

enum class RoomType(val title: String, val subtitle: String) {
    LOBBY("Central Lobby", "Choose a wing or walk through a portal"),
    PHOTOS("Photos Gallery", "Curated 3D exhibition corridor"),
    VIDEOS("3D Cinema", "Private theater with live playback")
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
    val proceduralIndex: Int = -1
) {
    val aspectRatio: Float
        get() {
            if (width <= 0 || height <= 0) return 1.33f
            return (width.toFloat() / height.toFloat()).coerceIn(0.5f, 2.2f)
        }
}
