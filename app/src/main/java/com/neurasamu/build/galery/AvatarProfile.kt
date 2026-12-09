package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Color
import org.json.JSONObject

enum class AvatarEmote(val label: String, val icon: String, val durationMs: Long) {
    NONE("Idle", "•", 0L),
    WAVE("Wave", "👋", 2600L),
    DANCE("Dance", "🕺", 4500L),
    CLAP("Clap", "👏", 2400L),
    CHEER("Cheer", "🙌", 2600L),
    JUMP("Jump", "⚡", 1800L);

    companion object {
        fun fromName(raw: String?): AvatarEmote {
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
        }
    }
}

data class AvatarCustomization(
    val skinColor: Int = 0xFFD9AB8A.toInt(),
    val hairColor: Int = 0xFF1A1C24.toInt(),
    val jacketColor: Int = 0xFF262A3B.toInt(),
    val pantsColor: Int = 0xFF1A1C26.toInt(),
    val accentColor: Int = 0xFFD8AB5C.toInt()
) {
    fun toJson(): JSONObject = JSONObject()
        .put("sk", skinColor)
        .put("hr", hairColor)
        .put("jk", jacketColor)
        .put("pt", pantsColor)
        .put("ac", accentColor)

    companion object {
        private const val PREF_NAME = "samu_avatar_profile"
        private const val KEY_JSON = "avatar_v1"

        val skinPalette = intArrayOf(
            0xFFF2C9AC.toInt(), 0xFFD9AB8A.toInt(), 0xFFC08B68.toInt(),
            0xFF9A6646.toInt(), 0xFF6E452C.toInt(), 0xFF4A2E1D.toInt()
        )
        val hairPalette = intArrayOf(
            0xFF14161D.toInt(), 0xFF3E2723.toInt(), 0xFF8D5524.toInt(),
            0xFFD8AB5C.toInt(), 0xFFE5E7EB.toInt(), 0xFFC82848.toInt(), 0xFF00B4D8.toInt()
        )
        val jacketPalette = intArrayOf(
            0xFF262A3B.toInt(), 0xFF1B3B5A.toInt(), 0xFF6B1D2C.toInt(),
            0xFF1B4332.toInt(), 0xFF3C1E5C.toInt(), 0xFFE5E2DC.toInt(), 0xFF18181B.toInt()
        )
        val pantsPalette = intArrayOf(
            0xFF1A1C26.toInt(), 0xFF24344D.toInt(), 0xFF3D342B.toInt(),
            0xFF27272A.toInt(), 0xFF3A4A3E.toInt(), 0xFFD6D3CD.toInt()
        )
        val accentPalette = intArrayOf(
            0xFFD8AB5C.toInt(), 0xFF00E5FF.toInt(), 0xFFFF4FD8.toInt(),
            0xFF3BF5A4.toInt(), 0xFFFF5A5F.toInt(), 0xFF9D6BFF.toInt()
        )

        fun fromJson(obj: JSONObject?): AvatarCustomization {
            if (obj == null) return AvatarCustomization()
            return AvatarCustomization(
                skinColor = obj.optInt("sk", 0xFFD9AB8A.toInt()),
                hairColor = obj.optInt("hr", 0xFF1A1C24.toInt()),
                jacketColor = obj.optInt("jk", 0xFF262A3B.toInt()),
                pantsColor = obj.optInt("pt", 0xFF1A1C26.toInt()),
                accentColor = obj.optInt("ac", 0xFFD8AB5C.toInt())
            )
        }

        fun save(context: Context, profile: AvatarCustomization) {
            try {
                context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_JSON, profile.toJson().toString())
                    .apply()
            } catch (_: Throwable) {}
        }

        fun load(context: Context): AvatarCustomization {
            return try {
                val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_JSON, null) ?: return AvatarCustomization()
                fromJson(JSONObject(raw))
            } catch (_: Throwable) {
                AvatarCustomization()
            }
        }

        fun rgbFloats(argb: Int): FloatArray = floatArrayOf(
            Color.red(argb) / 255f,
            Color.green(argb) / 255f,
            Color.blue(argb) / 255f
        )
    }
}
