package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min

class AvatarCustomizationOverlay(
    private val context: Context,
    initialProfile: AvatarCustomization,
    private val onProfileChanged: (AvatarCustomization) -> Unit,
    private val onPreviewEmote: (AvatarEmote) -> Unit,
    private val onRotateAvatar: (dx: Float) -> Unit,
    private val onStartGallery: (AvatarCustomization) -> Unit
) : FrameLayout(context) {

    private var profile = initialProfile
    private var lastDragX = 0f

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusable = true

        // Dragging anywhere on the open center area spins the 3D character 360°!
        setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastDragX = ev.x; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - lastDragX
                    lastDragX = ev.x
                    onRotateAvatar(dx)
                    true
                }
                else -> false
            }
        }

        // Top Header Banner
        val topBanner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = makePillBg(0xB80E111B.toInt(), 0x66D8AB5C.toInt(), dp(16).toFloat())
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        val title = TextView(context).apply {
            text = "SaMu Gallery · Avatar Studio"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val sub = TextView(context).apply {
            text = "Drag screen to rotate 360° · Customize look & tap START"
            setTextColor(Color.parseColor("#CFC8BA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        }
        topBanner.addView(title)
        topBanner.addView(sub)
        addView(
            topBanner,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(12)
            }
        )

        // Left Compact Wardrobe Swatches Panel
        val leftPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = makePillBg(0xCC0E111B.toInt(), 0x55D8AB5C.toInt(), dp(16).toFloat())
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val panelW = min(dp(205), (resources.displayMetrics.widthPixels * 0.34f).toInt())

        leftPanel.addView(buildSwatchRow("Skin", AvatarCustomization.skinPalette) { c ->
            profile = profile.copy(skinColor = c); emitProfile()
        })
        leftPanel.addView(buildSwatchRow("Hair", AvatarCustomization.hairPalette) { c ->
            profile = profile.copy(hairColor = c); emitProfile()
        })
        leftPanel.addView(buildSwatchRow("Jacket", AvatarCustomization.jacketPalette) { c ->
            profile = profile.copy(jacketColor = c); emitProfile()
        })
        leftPanel.addView(buildSwatchRow("Pants", AvatarCustomization.pantsPalette) { c ->
            profile = profile.copy(pantsColor = c); emitProfile()
        })
        leftPanel.addView(buildSwatchRow("Neon Glow", AvatarCustomization.accentPalette) { c ->
            profile = profile.copy(accentColor = c); emitProfile()
        })

        addView(
            leftPanel,
            LayoutParams(panelW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = dp(12)
            }
        )

        // Right Compact Emote Preview Panel
        val rightPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = makePillBg(0xCC0E111B.toInt(), 0x5500E5FF.toInt(), dp(16).toFloat())
            setPadding(dp(9), dp(9), dp(9), dp(9))
        }
        val emHdr = TextView(context).apply {
            text = "Test Emotes"
            setTextColor(Color.parseColor("#6CEEFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(6))
        }
        rightPanel.addView(emHdr)
        for (em in listOf(AvatarEmote.WAVE, AvatarEmote.DANCE, AvatarEmote.CLAP, AvatarEmote.CHEER, AvatarEmote.JUMP)) {
            val btn = TextView(context).apply {
                text = "${em.icon} ${em.label}"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, dp(10), 0)
                background = makePillBg(0xAA1D2234.toInt(), 0x5500E5FF.toInt(), dp(12).toFloat())
                setOnClickListener { onPreviewEmote(em) }
            }
            rightPanel.addView(btn, LinearLayout.LayoutParams(dp(96), dp(30)).apply { bottomMargin = dp(5) })
        }
        addView(
            rightPanel,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.END).apply {
                marginEnd = dp(12)
            }
        )

        // Bottom Center Big START Button (Drops character into 1st-person Lobby!)
        val startBtn = TextView(context).apply {
            text = "▶  START GALLERY"
            setTextColor(Color.parseColor("#181208"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(28), 0, dp(28), 0)
            background = makePillBg(0xFFD8AB5C.toInt(), 0xFFFFE5A8.toInt(), dp(22).toFloat())
            elevation = dp(8).toFloat()
            setOnClickListener {
                AvatarCustomization.save(context, profile)
                this@AvatarCustomizationOverlay.visibility = View.GONE
                onStartGallery(profile)
            }
        }
        addView(
            startBtn,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(18)
            }
        )
    }

    private fun emitProfile() {
        AvatarCustomization.save(context, profile)
        onProfileChanged(profile)
    }

    private fun buildSwatchRow(label: String, colors: IntArray, onPick: (Int) -> Unit): LinearLayout {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val lbl = TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#D8AB5C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(3))
        }
        col.addView(lbl)

        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for (c in colors) {
            val dot = View(context).apply {
                background = makePillBg(c, 0xCCFFFFFF.toInt(), dp(12).toFloat())
                setOnClickListener { onPick(c) }
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(6) })
        }
        scroll.addView(row)
        col.addView(scroll)
        return col
    }

    private fun makePillBg(fill: Int, stroke: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
            setStroke(dp(1), stroke)
        }
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    }
}
