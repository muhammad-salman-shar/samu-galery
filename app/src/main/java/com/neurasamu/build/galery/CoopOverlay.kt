package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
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

class CoopOverlay(
    private val context: Context,
    private val onStartHost: (playerName: String) -> Unit,
    private val onJoinIp: (ip: String, playerName: String) -> Unit,
    private val onStartScan: () -> Unit,
    private val onStopScan: () -> Unit,
    private val onDisconnect: () -> Unit,
    private val onSyncVideoNow: () -> Unit,
    private val getLocalIp: () -> String,
    private val getDefaultName: () -> String
) : FrameLayout(context) {

    private val statusText: TextView
    private val ipInfoText: TextView
    private val nameInput: EditText
    private val ipInput: EditText
    private val hostBtn: TextView
    private val scanBtn: TextView
    private val joinBtn: TextView
    private val syncBtn: TextView
    private val disconnectBtn: TextView
    private val discoveredList: LinearLayout

    private var currentRole: CoopRole = CoopRole.NONE
    private var currentConnected: Boolean = false

    init {
        setBackgroundColor(0xBB07080F.toInt())
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setOnClickListener { close() }

        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val cardW = min(dp(440), (screenW * 0.88f).toInt())
        val cardMaxH = min(dp(420), (screenH * 0.88f).toInt())

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = makePillBg(0xF210131E.toInt(), 0x88D8AB5C.toInt(), dp(18).toFloat())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        // Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val title = TextView(context).apply {
            text = "2-Player 3D Co-op"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val closeBtn = makeBtn("Close", 0xAA262238.toInt(), Color.WHITE).apply {
            setOnClickListener { close() }
        }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)))
        card.addView(header)

        val scroll = ScrollView(context)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Live Status Pill
        statusText = TextView(context).apply {
            text = "Offline · Ready for Wi-Fi, Hotspot, or Bluetooth Tethering"
            setTextColor(Color.parseColor("#6CEEFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            background = makePillBg(0xFF161B2B.toInt(), 0x5500E5FF.toInt(), dp(10).toFloat())
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        body.addView(statusText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        ipInfoText = TextView(context).apply {
            text = "Your Device IP: ${getLocalIp()}  (Connect both phones to same Wi-Fi, Hotspot, or Bluetooth Tethering)"
            setTextColor(Color.parseColor("#B8B0A0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        }
        body.addView(ipInfoText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        // Nickname Input
        nameInput = EditText(context).apply {
            setText(getDefaultName())
            hint = "Your Avatar Name"
            setTextColor(Color.WHITE)
            setHintTextColor(0x88B8B0A0.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine(true)
            background = makePillBg(0xFF171A26.toInt(), 0x55D8AB5C.toInt(), dp(10).toFloat())
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        body.addView(nameInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        // Primary Actions Row: Host vs Scan vs Disconnect
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hostBtn = makeBtn("Host My Gallery", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val n = nameInput.text.toString().trim().ifEmpty { getDefaultName() }
                onStartHost(n)
            }
        }
        scanBtn = makeBtn("Scan Nearby", 0xFF00E5FF.toInt(), Color.parseColor("#08141E")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                onStartScan()
                Toast.makeText(context, "Scanning local network for Host...", Toast.LENGTH_SHORT).show()
            }
        }
        syncBtn = makeBtn("Re-Sync TV", 0xAA2D2248.toInt(), Color.parseColor("#D8B8FF")).apply {
            visibility = View.GONE
            setOnClickListener {
                onSyncVideoNow()
                Toast.makeText(context, "Synced Cinema TV to Friend", Toast.LENGTH_SHORT).show()
            }
        }
        disconnectBtn = makeBtn("Disconnect", 0xAA4A1C24.toInt(), Color.parseColor("#FFB4B4")).apply {
            visibility = View.GONE
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { onDisconnect() }
        }
        actionRow.addView(hostBtn, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) })
        actionRow.addView(scanBtn, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) })
        actionRow.addView(syncBtn, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) })
        actionRow.addView(disconnectBtn, LinearLayout.LayoutParams(0, dp(34), 1f))
        body.addView(actionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        // Manual IP Join Row (works instantly over Hotspot / Bluetooth Tethering too)
        val ipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ipInput = EditText(context).apply {
            hint = "Host IP (e.g. 192.168.43.1)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(Color.WHITE)
            setHintTextColor(0x88B8B0A0.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setSingleLine(true)
            background = makePillBg(0xFF171A26.toInt(), 0x5500E5FF.toInt(), dp(10).toFloat())
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        joinBtn = makeBtn("Join IP", 0xAA1F3A4D.toInt(), Color.parseColor("#6CEEFF")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val targetIp = ipInput.text.toString().trim()
                if (targetIp.isEmpty()) {
                    Toast.makeText(context, "Enter Host IP or tap a nearby Host below", Toast.LENGTH_SHORT).show()
                } else {
                    val n = nameInput.text.toString().trim().ifEmpty { getDefaultName() }
                    onJoinIp(targetIp, n)
                }
            }
        }
        ipRow.addView(ipInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        ipRow.addView(joinBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)))
        body.addView(ipRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        val nearHdr = TextView(context).apply {
            text = "Nearby Hosts (Auto-Detected):"
            setTextColor(Color.parseColor("#D8AB5C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
        }
        body.addView(nearHdr, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(4)
        })

        discoveredList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        renderDiscoveredHosts(emptyList())
        body.addView(discoveredList)

        scroll.addView(body, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        addView(card, LayoutParams(cardW, cardMaxH, Gravity.CENTER))
    }

    fun open() {
        visibility = View.VISIBLE
        ipInfoText.text = "Your Device IP: ${getLocalIp()}  (Same Wi-Fi, Mobile Hotspot, or Bluetooth Tethering)"
        if (currentRole == CoopRole.NONE) {
            onStartScan()
        }
    }

    fun close() {
        visibility = View.GONE
        onStopScan()
    }

    fun updateStatus(role: CoopRole, connected: Boolean, text: String) {
        currentRole = role
        currentConnected = connected
        statusText.text = text
        ipInfoText.text = "Your Device IP: ${getLocalIp()}  (Same Wi-Fi, Mobile Hotspot, or Bluetooth Tethering)"

        val isOffline = (role == CoopRole.NONE)
        hostBtn.visibility = if (isOffline) View.VISIBLE else View.GONE
        scanBtn.visibility = if (isOffline) View.VISIBLE else View.GONE
        disconnectBtn.visibility = if (!isOffline) View.VISIBLE else View.GONE
        syncBtn.visibility = if (role == CoopRole.HOST && connected) View.VISIBLE else View.GONE
    }

    fun renderDiscoveredHosts(hosts: List<DiscoveredHost>) {
        discoveredList.removeAllViews()
        if (hosts.isEmpty()) {
            val empty = TextView(context).apply {
                text = "No nearby Host found yet — ask Player 1 to tap 'Host My Gallery' or enter their IP above."
                setTextColor(Color.parseColor("#8E887C"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dp(4), dp(6), dp(4), dp(6))
            }
            discoveredList.addView(empty)
            return
        }

        for (h in hosts) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makePillBg(0xFF171B2A.toInt(), 0x5500E5FF.toInt(), dp(10).toFloat())
                setPadding(dp(10), dp(7), dp(8), dp(7))
            }
            val info = TextView(context).apply {
                text = "${h.name}  (${h.ip})"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val joinOne = makeBtn("Join", 0xFF00E5FF.toInt(), Color.parseColor("#08141E")).apply {
                typeface = Typeface.DEFAULT_BOLD
                setOnClickListener {
                    val n = nameInput.text.toString().trim().ifEmpty { getDefaultName() }
                    onJoinIp(h.ip, n)
                }
            }
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            row.addView(joinOne, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)))
            discoveredList.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            })
        }
    }

    private fun makeBtn(label: String, bg: Int, fg: Int): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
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

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    }
}
