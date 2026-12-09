package com.neurasamu.build.galery

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.min

class DoorLockOverlay(
    private val context: Context,
    private val lockManager: RoomLockManager,
    private val onPlayBeep: (success: Boolean) -> Unit,
    private val onLockStateChanged: (doorId: String) -> Unit
) : FrameLayout(context) {

    private var activeDoorId: String = ""
    private var activeDoorTitle: String = ""
    private var pendingUnlockAction: (() -> Unit)? = null

    private val titleText: TextView
    private val ledBadge: TextView
    private val bodyCol: LinearLayout

    init {
        setBackgroundColor(0xC607080F.toInt())
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener { close() }

        val screenW = resources.displayMetrics.widthPixels
        val cardW = min(dp(390), (screenW * 0.88f).toInt())

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = makePillBg(0xF5111420.toInt(), 0x88D8AB5C.toInt(), dp(18).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        titleText = TextView(context).apply {
            text = "Door Locker"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val closeBtn = makeBtn("Close", 0xAA262238.toInt(), Color.WHITE).apply {
            setOnClickListener { close() }
        }
        header.addView(titleText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)))
        card.addView(header)

        ledBadge = TextView(context).apply {
            text = "● OPEN · NO PIN"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        card.addView(ledBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        val scroll = ScrollView(context)
        bodyCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(bodyCol, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        addView(card, LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    fun openForLocker(doorId: String, doorTitle: String, onUnlockedCallback: (() -> Unit)? = null) {
        activeDoorId = doorId
        activeDoorTitle = doorTitle
        pendingUnlockAction = onUnlockedCallback
        visibility = View.VISIBLE
        renderPanel()
    }

    fun close() {
        visibility = View.GONE
        pendingUnlockAction = null
    }

    private fun renderPanel() {
        bodyCol.removeAllViews()
        titleText.text = "🔐 $activeDoorTitle Locker"

        val hasPin = lockManager.hasPin(activeDoorId)
        val isLocked = lockManager.isLockedNow(activeDoorId)

        when {
            !hasPin -> {
                ledBadge.text = "🟢 LED GREEN · UNLOCKED (NO PIN)"
                ledBadge.setTextColor(Color.parseColor("#3BF5A4"))
                ledBadge.background = makePillBg(0xFF0E241C.toInt(), 0x883BF5A4.toInt(), dp(10).toFloat())
                renderSetPinView()
            }
            isLocked -> {
                ledBadge.text = "🔴 LED RED · ROOM LOCKED"
                ledBadge.setTextColor(Color.parseColor("#FF6B78"))
                ledBadge.background = makePillBg(0xFF281016.toInt(), 0x88FF4A5A.toInt(), dp(10).toFloat())
                renderLockedView()
            }
            else -> {
                ledBadge.text = "🟡 UNLOCKED FOR THIS SESSION (PIN ACTIVE)"
                ledBadge.setTextColor(Color.parseColor("#FFD166"))
                ledBadge.background = makePillBg(0xFF262010.toInt(), 0x88FFD166.toInt(), dp(10).toFloat())
                renderSessionUnlockedView()
            }
        }
    }

    private fun renderSetPinView() {
        val hint = TextView(context).apply {
            text = "Set a 4+ character PIN/Password to lock this door. The 3D Locker LED will turn RED."
            setTextColor(Color.parseColor("#B8B0A0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        }
        bodyCol.addView(hint, lpMarginBottom(8))

        val pinInput = makeInput("Enter new PIN (4+ characters)", isPassword = true)
        val confirmInput = makeInput("Confirm PIN", isPassword = true)
        val qInput = makeInput("Recovery Question (e.g. Favorite color?)", isPassword = false)
        val aInput = makeInput("Recovery Answer (for Forgot PIN)", isPassword = false)

        bodyCol.addView(pinInput, lpMarginBottom(7))
        bodyCol.addView(confirmInput, lpMarginBottom(7))
        bodyCol.addView(qInput, lpMarginBottom(7))
        bodyCol.addView(aInput, lpMarginBottom(10))

        val lockBtn = makeBtn("🔒 Lock Room", 0xFFFF4A5A.toInt(), Color.WHITE).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val p1 = pinInput.text.toString().trim()
                val p2 = confirmInput.text.toString().trim()
                if (p1.length < 4) {
                    onPlayBeep(false)
                    Toast.makeText(context, "PIN must be at least 4 characters!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (p1 != p2) {
                    onPlayBeep(false)
                    Toast.makeText(context, "PINs do not match!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val q = qInput.text.toString().trim().ifEmpty { "What is your secret word?" }
                val a = aInput.text.toString().trim()
                if (a.isEmpty()) {
                    onPlayBeep(false)
                    Toast.makeText(context, "Enter a Recovery Answer for Forgot PIN", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                lockManager.setPin(activeDoorId, p1, q, a)
                onPlayBeep(true)
                onLockStateChanged(activeDoorId)
                Toast.makeText(context, "$activeDoorTitle locked! LED is now RED.", Toast.LENGTH_SHORT).show()
                close()
            }
        }
        bodyCol.addView(lockBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)))
    }

    private fun renderLockedView() {
        val pinInput = makeInput("Enter 4+ character PIN to unlock...", isPassword = true)
        bodyCol.addView(pinInput, lpMarginBottom(10))

        val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val unlockBtn = makeBtn("🔓 Unlock", 0xFF3BF5A4.toInt(), Color.parseColor("#0A1D14")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val p = pinInput.text.toString().trim()
                if (lockManager.unlockForSession(activeDoorId, p)) {
                    onPlayBeep(true)
                    onLockStateChanged(activeDoorId)
                    val cb = pendingUnlockAction
                    close()
                    Toast.makeText(context, "$activeDoorTitle unlocked!", Toast.LENGTH_SHORT).show()
                    cb?.invoke()
                } else {
                    onPlayBeep(false)
                    Toast.makeText(context, "Wrong PIN!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val removeBtn = makeBtn("Remove PIN", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val p = pinInput.text.toString().trim()
                if (lockManager.removePin(activeDoorId, p)) {
                    onPlayBeep(true)
                    onLockStateChanged(activeDoorId)
                    val cb = pendingUnlockAction
                    close()
                    Toast.makeText(context, "Password removed! LED is now GREEN.", Toast.LENGTH_SHORT).show()
                    cb?.invoke()
                } else {
                    onPlayBeep(false)
                    Toast.makeText(context, "Enter the current PIN first to remove lock!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        btnRow.addView(unlockBtn, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
        btnRow.addView(removeBtn, LinearLayout.LayoutParams(0, dp(36), 1f))
        bodyCol.addView(btnRow, lpMarginBottom(8))

        val forgotBtn = makeBtn("Forgot PIN?", 0xAA25283B.toInt(), Color.parseColor("#6CEEFF")).apply {
            setOnClickListener { promptForgotPin() }
        }
        bodyCol.addView(forgotBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)))
    }

    private fun renderSessionUnlockedView() {
        val lockNowBtn = makeBtn("🔒 Lock Room Again (Red LED)", 0xFFFF4A5A.toInt(), Color.WHITE).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                lockManager.lockNow(activeDoorId)
                onPlayBeep(true)
                onLockStateChanged(activeDoorId)
                Toast.makeText(context, "$activeDoorTitle locked!", Toast.LENGTH_SHORT).show()
                close()
            }
        }
        bodyCol.addView(lockNowBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)).apply {
            bottomMargin = dp(10)
        })

        val pinInput = makeInput("Enter current PIN to permanently remove lock...", isPassword = true)
        bodyCol.addView(pinInput, lpMarginBottom(8))

        val removeBtn = makeBtn("🟢 Remove Password Permanently", 0xFF3BF5A4.toInt(), Color.parseColor("#0A1D14")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val p = pinInput.text.toString().trim()
                if (lockManager.removePin(activeDoorId, p)) {
                    onPlayBeep(true)
                    onLockStateChanged(activeDoorId)
                    Toast.makeText(context, "Password removed! Locker LED is now GREEN.", Toast.LENGTH_SHORT).show()
                    close()
                } else {
                    onPlayBeep(false)
                    Toast.makeText(context, "Wrong PIN!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        bodyCol.addView(removeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)).apply {
            bottomMargin = dp(8)
        })

        val forgotBtn = makeBtn("Forgot PIN?", 0xAA25283B.toInt(), Color.parseColor("#6CEEFF")).apply {
            setOnClickListener { promptForgotPin() }
        }
        bodyCol.addView(forgotBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)))
    }

    private fun promptForgotPin() {
        val question = lockManager.getRecoveryQuestion(activeDoorId)
        val input = makeInput("Type your recovery answer...", isPassword = false)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(4))
            addView(TextView(context).apply {
                text = "Recovery Question:\n$question"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, 0, 0, dp(10))
            })
            addView(input)
        }
        AlertDialog.Builder(context)
            .setTitle("Forgot PIN — Recovery")
            .setView(box)
            .setPositiveButton("Reset Lock") { _, _ ->
                val ans = input.text.toString().trim()
                if (lockManager.resetPinWithRecovery(activeDoorId, ans)) {
                    onPlayBeep(true)
                    onLockStateChanged(activeDoorId)
                    Toast.makeText(context, "Recovery verified! Lock removed (Green LED).", Toast.LENGTH_SHORT).show()
                    renderPanel()
                } else {
                    onPlayBeep(false)
                    Toast.makeText(context, "Wrong recovery answer!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun makeInput(hintText: String, isPassword: Boolean): EditText {
        return EditText(context).apply {
            hint = hintText
            setTextColor(Color.WHITE)
            setHintTextColor(0x88B8B0A0.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine(true)
            inputType = if (isPassword) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            background = makePillBg(0xFF171A26.toInt(), 0x55D8AB5C.toInt(), dp(10).toFloat())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
    }

    private fun makeBtn(label: String, bg: Int, fg: Int): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            background = makePillBg(bg, 0x55D8AB5C.toInt(), dp(12).toFloat())
            isClickable = true
            isFocusable = true
        }
    }

    private fun makePillBg(fill: Int, stroke: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
            setStroke(dp(1), stroke)
        }
    }

    private fun lpMarginBottom(dpVal: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(dpVal) }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    }
}
