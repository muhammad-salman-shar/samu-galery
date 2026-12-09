package com.neurasamu.build.galery

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

class CustomRoomManagerOverlay(
    private val context: Context,
    private val scope: CoroutineScope,
    private val thumbCache: LruCache<Long, Bitmap>,
    private val getAllPhotos: () -> List<MediaItem>,
    private val getAllVideos: () -> List<MediaItem>,
    private val getAllAudios: () -> List<MediaItem> = { emptyList() },
    private val getAllDocuments: () -> List<MediaItem> = { emptyList() },
    private val onEnterCustomRoom: (CustomRoomFolder) -> Unit,
    private val onRoomsSaved: (List<CustomRoomFolder>) -> Unit,
    private val onVaultCreated: (CustomRoomFolder) -> Unit = {}
) : FrameLayout(context) {

    private enum class ScreenMode { FOLDERS, FOLDER_DETAIL, ADD_PICKER }

    private val folders = mutableListOf<CustomRoomFolder>()
    private var mode = ScreenMode.FOLDERS
    private var activeFolder: CustomRoomFolder? = null
    private var othersFilterCat: RoomCategory = RoomCategory.PHOTOS
    private val selectedForAdd = LinkedHashSet<Long>()

    private val headerTitle: TextView
    private val backBtn: TextView
    private val primaryBtn: TextView
    private val secondaryBtn: TextView
    private val contentRows: LinearLayout
    private val scrollView: ScrollView

    init {
        setBackgroundColor(0xF60B0C12.toInt())
        visibility = View.GONE
        isClickable = true
        isFocusable = true

        val mainCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makePillBg(0xFF141622.toInt(), 0x66D8AB5C.toInt(), dp(14).toFloat())
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        backBtn = makeBtn("← Back", 0xAA25283B.toInt(), Color.WHITE).apply {
            visibility = View.GONE
            setOnClickListener { handleBackNavigation() }
        }
        headerTitle = TextView(context).apply {
            text = "My 3D Room Folders"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
        }
        secondaryBtn = makeBtn("Add Files", 0xAA25283B.toInt(), Color.WHITE).apply {
            visibility = View.GONE
        }
        primaryBtn = makeBtn("+ New Room", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
        }
        val closeBtn = makeBtn("Close", 0xAA2A2028.toInt(), Color.parseColor("#FFB4B4")).apply {
            setOnClickListener { close() }
        }

        topBar.addView(backBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        topBar.addView(headerTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(secondaryBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        topBar.addView(primaryBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        topBar.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)))
        mainCol.addView(topBar)

        scrollView = ScrollView(context).apply { setPadding(0, dp(12), 0, 0) }
        contentRows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scrollView.addView(contentRows, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        mainCol.addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        addView(mainCol, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun setFolders(loaded: List<CustomRoomFolder>) {
        folders.clear()
        folders.addAll(loaded)
    }

    fun open() {
        mode = ScreenMode.FOLDERS
        activeFolder = null
        visibility = View.VISIBLE
        renderCurrentScreen()
    }

    fun close() {
        visibility = View.GONE
    }

    fun handleBackNavigation(): Boolean {
        if (visibility != View.VISIBLE) return false
        when (mode) {
            ScreenMode.ADD_PICKER -> {
                mode = ScreenMode.FOLDER_DETAIL
                selectedForAdd.clear()
                renderCurrentScreen()
            }
            ScreenMode.FOLDER_DETAIL -> {
                mode = ScreenMode.FOLDERS
                activeFolder = null
                renderCurrentScreen()
            }
            ScreenMode.FOLDERS -> close()
        }
        return true
    }

    private fun persist() {
        MediaRepository.saveCustomRooms(context, folders)
        onRoomsSaved(folders.toList())
    }

    private fun renderCurrentScreen() {
        contentRows.removeAllViews()
        scrollView.scrollTo(0, 0)

        when (mode) {
            ScreenMode.FOLDERS -> renderFoldersList()
            ScreenMode.FOLDER_DETAIL -> renderFolderDetail()
            ScreenMode.ADD_PICKER -> renderAddMediaPicker()
        }
    }

    private fun parentWingDescription(cat: RoomCategory): String {
        return when (cat) {
            RoomCategory.PHOTOS -> "Door inside Photos Gallery"
            RoomCategory.VIDEOS -> "Door inside Cinema Room"
            RoomCategory.AUDIO -> "Door inside Music Hub"
            RoomCategory.DOCUMENTS -> "Door inside Documents Library"
            RoomCategory.OTHERS -> "Door inside Central Lobby (Mixed)"
            RoomCategory.VAULT -> "PIN-Protected Secret Vault in Lobby"
        }
    }

    private fun renderFoldersList() {
        backBtn.visibility = View.GONE
        secondaryBtn.visibility = View.GONE
        headerTitle.text = "Custom 3D Rooms (${folders.size})"
        primaryBtn.text = "+ New Room"
        primaryBtn.setOnClickListener { promptCategoryThenName() }

        if (folders.isEmpty()) {
            val empty = TextView(context).apply {
                text = "No custom rooms created yet.\nTap '+ New Room', pick a category (Photos, Videos, Audios, Documents, or Others), and its 3D Door will automatically appear inside that room!"
                setTextColor(Color.parseColor("#B8B0A0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(54), dp(24), dp(24))
            }
            contentRows.addView(empty)
            return
        }

        for (folder in folders) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makePillBg(0xFF151824.toInt(), folder.category.accentColor, dp(14).toFloat())
                setPadding(dp(14), dp(12), dp(12), dp(12))
                setOnClickListener {
                    activeFolder = folder
                    mode = ScreenMode.FOLDER_DETAIL
                    renderCurrentScreen()
                }
            }

            val icon = TextView(context).apply {
                text = folder.category.icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                setPadding(0, 0, dp(12), 0)
            }
            val infoCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val nameTxt = TextView(context).apply {
                text = folder.name
                setTextColor(Color.parseColor("#F4EFE4"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val subTxt = TextView(context).apply {
                text = "${folder.category.label} · ${folder.items.size} file(s) · ${parentWingDescription(folder.category)}"
                setTextColor(folder.category.accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            }
            infoCol.addView(nameTxt)
            infoCol.addView(subTxt)

            val openBtn = makeBtn("Files", 0xAA25283B.toInt(), Color.WHITE).apply {
                setOnClickListener {
                    activeFolder = folder
                    mode = ScreenMode.FOLDER_DETAIL
                    renderCurrentScreen()
                }
            }
            val enter3dBtn = makeBtn("Enter 3D", folder.category.accentColor, Color.parseColor("#11131A")).apply {
                typeface = Typeface.DEFAULT_BOLD
                setOnClickListener {
                    if (folder.items.isEmpty()) {
                        Toast.makeText(context, "Add at least 1 file to '${folder.name}' first", Toast.LENGTH_SHORT).show()
                        activeFolder = folder
                        mode = ScreenMode.ADD_PICKER
                        othersFilterCat = RoomCategory.PHOTOS
                        selectedForAdd.clear()
                        renderCurrentScreen()
                    } else {
                        close()
                        onEnterCustomRoom(folder)
                    }
                }
            }
            val delBtn = makeBtn("Del", 0xAA3A1C22.toInt(), Color.parseColor("#FF9E9E")).apply {
                setOnClickListener {
                    folders.remove(folder)
                    persist()
                    renderCurrentScreen()
                }
            }

            card.addView(icon)
            card.addView(infoCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(openBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
            card.addView(enter3dBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
            card.addView(delBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)))

            contentRows.addView(
                card,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        }
    }

    private fun renderFolderDetail() {
        val folder = activeFolder ?: return
        backBtn.visibility = View.VISIBLE
        headerTitle.text = "${folder.category.icon} ${folder.name} (${folder.items.size})"

        secondaryBtn.visibility = View.VISIBLE
        secondaryBtn.text = "+ Add ${folder.category.label}"
        secondaryBtn.setOnClickListener {
            mode = ScreenMode.ADD_PICKER
            othersFilterCat = RoomCategory.PHOTOS
            selectedForAdd.clear()
            renderCurrentScreen()
        }

        primaryBtn.text = "Enter 3D Room"
        primaryBtn.setOnClickListener {
            if (folder.items.isEmpty()) {
                Toast.makeText(context, "Add files to '${folder.name}' first", Toast.LENGTH_SHORT).show()
            } else {
                close()
                onEnterCustomRoom(folder)
            }
        }

        if (folder.items.isEmpty()) {
            val empty = TextView(context).apply {
                text = "This ${folder.category.label} room is empty.\nTap '+ Add ${folder.category.label}' to add files."
                setTextColor(Color.parseColor("#B8B0A0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(48), dp(20), dp(20))
            }
            contentRows.addView(empty)
            return
        }

        val hint = TextView(context).apply {
            text = "${parentWingDescription(folder.category)} · Tap any item to remove:"
            setTextColor(Color.parseColor("#B8B0A0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        contentRows.addView(hint)

        renderThumbnailGrid(
            items = folder.items,
            selectedIds = emptySet(),
            onTileClick = { item ->
                folder.items.removeAll { it.id == item.id }
                persist()
                Toast.makeText(context, "Removed ${item.title}", Toast.LENGTH_SHORT).show()
                renderCurrentScreen()
            }
        )
    }

    private fun renderAddMediaPicker() {
        val folder = activeFolder ?: return
        backBtn.visibility = View.VISIBLE
        headerTitle.text = "Add ${folder.category.label} → ${folder.name}"

        if (folder.category == RoomCategory.OTHERS || folder.category == RoomCategory.VAULT) {
            secondaryBtn.visibility = View.VISIBLE
            secondaryBtn.text = "Filter: ${othersFilterCat.label}"
            secondaryBtn.setOnClickListener {
                othersFilterCat = when (othersFilterCat) {
                    RoomCategory.PHOTOS -> RoomCategory.VIDEOS
                    RoomCategory.VIDEOS -> RoomCategory.AUDIO
                    RoomCategory.AUDIO -> RoomCategory.DOCUMENTS
                    else -> RoomCategory.PHOTOS
                }
                renderCurrentScreen()
            }
        } else {
            secondaryBtn.visibility = View.GONE
        }

        primaryBtn.text = "Done (${selectedForAdd.size})"
        primaryBtn.setOnClickListener {
            if (selectedForAdd.isEmpty()) {
                Toast.makeText(context, "Select at least 1 item first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val pool = getAllPhotos() + getAllVideos() + getAllAudios() + getAllDocuments()
            val existingIds = folder.items.map { it.id }.toHashSet()
            var added = 0
            for (id in selectedForAdd) {
                if (id !in existingIds) {
                    val found = pool.firstOrNull { it.id == id }
                    if (found != null) {
                        folder.items.add(found)
                        existingIds.add(id)
                        added++
                    }
                }
            }
            persist()
            selectedForAdd.clear()
            Toast.makeText(context, "Added $added file(s) & created 3D Door!", Toast.LENGTH_SHORT).show()
            mode = ScreenMode.FOLDER_DETAIL
            renderCurrentScreen()
        }

        val activeCat = if (folder.category == RoomCategory.OTHERS || folder.category == RoomCategory.VAULT) othersFilterCat else folder.category
        val source = when (activeCat) {
            RoomCategory.PHOTOS -> getAllPhotos()
            RoomCategory.VIDEOS -> getAllVideos()
            RoomCategory.AUDIO -> getAllAudios()
            RoomCategory.DOCUMENTS -> getAllDocuments()
            RoomCategory.OTHERS -> getAllPhotos()
            RoomCategory.VAULT -> getAllPhotos()
        }

        if (source.isEmpty()) {
            val empty = TextView(context).apply {
                text = "No ${activeCat.label} found on this device"
                setTextColor(Color.parseColor("#B8B0A0"))
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(48), dp(20), dp(20))
            }
            contentRows.addView(empty)
            return
        }

        renderThumbnailGrid(
            items = source.take(80),
            selectedIds = selectedForAdd,
            onTileClick = { item ->
                if (!selectedForAdd.remove(item.id)) {
                    selectedForAdd.add(item.id)
                }
                renderCurrentScreen()
            }
        )
    }

    private fun renderThumbnailGrid(
        items: List<MediaItem>,
        selectedIds: Set<Long>,
        onTileClick: (MediaItem) -> Unit
    ) {
        val cols = 4
        val screenW = resources.displayMetrics.widthPixels - dp(28)
        val cellSize = ((screenW - dp(8) * (cols - 1)) / cols).coerceIn(dp(64), dp(130))

        var i = 0
        while (i < items.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(8))
            }
            for (c in 0 until cols) {
                val idx = i + c
                if (idx < items.size) {
                    val item = items[idx]
                    val isSel = item.id in selectedIds
                    val tile = FrameLayout(context).apply {
                        background = makePillBg(
                            0xFF191B26.toInt(),
                            if (isSel) 0xFF00E5FF.toInt() else 0x44D8AB5C.toInt(),
                            dp(10).toFloat()
                        )
                        setPadding(dp(2), dp(2), dp(2), dp(2))
                        setOnClickListener { onTileClick(item) }
                    }
                    val img = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    tile.addView(img, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

                    if (isSel) {
                        val chk = TextView(context).apply {
                            text = "✓"
                            setTextColor(Color.parseColor("#0A1018"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            typeface = Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            background = makePillBg(0xFF00E5FF.toInt(), Color.WHITE, dp(11).toFloat())
                        }
                        tile.addView(chk, LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply {
                            topMargin = dp(4); marginEnd = dp(4)
                        })
                    }

                    val lbl = TextView(context).apply {
                        text = when {
                            item.isVideo -> "VID · ${item.title}"
                            item.isAudio -> "♫ ${item.title}"
                            item.isDocument -> "${item.artist} · ${item.title}"
                            else -> item.title
                        }
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setBackgroundColor(0x9908090F.toInt())
                        setPadding(dp(4), dp(1), dp(4), dp(1))
                    }
                    tile.addView(lbl, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

                    val cached = thumbCache.get(item.id)
                    if (cached != null && !cached.isRecycled) {
                        img.setImageBitmap(cached)
                    } else {
                        img.tag = item.id
                        scope.launch {
                            val bmp = withContext(Dispatchers.IO) {
                                MediaRepository.decodeGridThumb(context, item, min(cellSize, 200))
                            }
                            if (bmp != null) {
                                thumbCache.put(item.id, bmp)
                                if (img.tag == item.id && visibility == View.VISIBLE) {
                                    img.setImageBitmap(bmp)
                                }
                            }
                        }
                    }

                    row.addView(tile, LinearLayout.LayoutParams(0, cellSize, 1f).apply {
                        if (c < cols - 1) marginEnd = dp(8)
                    })
                } else {
                    row.addView(View(context), LinearLayout.LayoutParams(0, cellSize, 1f).apply {
                        if (c < cols - 1) marginEnd = dp(8)
                    })
                }
            }
            contentRows.addView(row)
            i += cols
        }
    }

    private fun promptCategoryThenName() {
        val cats = RoomCategory.entries
        val labels = cats.map { "${it.icon}  ${it.label}  —  ${parentWingDescription(it)}" }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle("Step 1: Choose Room Category")
            .setItems(labels) { _, which ->
                val chosenCat = cats[which]
                promptRoomName(chosenCat)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptRoomName(category: RoomCategory) {
        val input = EditText(context).apply {
            hint = "Enter room name (e.g. Favorites, Family, Work)"
            setSingleLine(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(context)
            .setTitle("Step 2: ${category.icon} ${category.label} Room Name")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "${category.label} ${folders.size + 1}" }
                val folder = CustomRoomFolder(
                    id = "room_${System.currentTimeMillis()}",
                    name = name,
                    category = category
                )
                folders.add(0, folder)
                persist()
                activeFolder = folder
                mode = ScreenMode.ADD_PICKER
                othersFilterCat = RoomCategory.PHOTOS
                selectedForAdd.clear()
                renderCurrentScreen()
                if (category == RoomCategory.VAULT) {
                    onVaultCreated(folder)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun makeBtn(label: String, bg: Int, fg: Int): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            setPadding(dp(11), 0, dp(11), 0)
            background = makePillBg(bg, 0x55D8AB5C.toInt(), dp(15).toFloat())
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
