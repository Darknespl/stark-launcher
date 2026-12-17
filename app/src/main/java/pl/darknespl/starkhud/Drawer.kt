package pl.darknespl.starkhud

import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.util.Locale

class Drawer(private val a: MainActivity, private val host: FrameLayout) {

    companion object {
        const val COLS = 4
    }

    sealed class Row {
        class Header(val title: String) : Row()
        class Apps(val apps: List<AppEntry>) : Row()
    }

    private val search: EditText
    private val list: ListView
    private val index: LinearLayout
    private val footer: TextView
    private val adapter = RowAdapter()
    private var rows: List<Row> = emptyList()
    private val headerPos = LinkedHashMap<String, Int>()
    private var cat = "WSZYSTKIE"
    private val chipRow: LinearLayout
    private val catOrder = listOf("WSZYSTKIE", "SPOŁECZNOŚCI", "MULTIMEDIA", "GRY", "INTERNET", "PRACA", "PODRÓŻE", "INNE")

    val isShown: Boolean
        get() = host.visibility == View.VISIBLE

    init {
        host.isClickable = true
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Holo.PANEL)
            setPadding(a.dp(12), a.dp(18), a.dp(4), a.dp(10))
        }

        val top = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        search = EditText(a).apply {
            hint = "szukaj aplikacji..."
            setHintTextColor(Holo.LINE)
            setTextColor(Holo.CYAN)
            typeface = Fonts.mono
            textSize = 16f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = Holo.frame(a)
            setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10))
        }
        top.addView(search, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        val close = Holo.label(a, "[ X ]", 16f).apply {
            setPadding(a.dp(12), a.dp(8), a.dp(10), a.dp(8))
            setOnClickListener { hide() }
        }
        top.addView(close)
        root.addView(top, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        chipRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val chipScroll = android.widget.HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, a.dp(10), 0, a.dp(2))
            addView(chipRow)
        }
        root.addView(chipScroll, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))

        val body = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        list = ListView(a).apply {
            divider = null
            isVerticalScrollBarEnabled = false
            setSelector(android.R.color.transparent)
        }
        list.adapter = adapter
        body.addView(list, LinearLayout.LayoutParams(0, Holo.MATCH, 1f))
        index = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        body.addView(index, LinearLayout.LayoutParams(a.dp(28), Holo.MATCH))
        root.addView(body, LinearLayout.LayoutParams(Holo.MATCH, 0, 1f))

        footer = Holo.label(a, "", 11f, Holo.SOFT).apply {
            setPadding(a.dp(6), a.dp(10), a.dp(6), a.dp(4))
            setOnClickListener { a.showHiddenDialog() }
        }
        root.addView(footer, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        host.addView(root, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isShown) rebuild()
            }
        })
        search.setOnEditorActionListener { _, _, _ ->
            val firstApps = rows.firstOrNull { it is Row.Apps } as? Row.Apps
            val app = firstApps?.apps?.firstOrNull()
            if (app != null) a.launch(app)
            true
        }

        index.setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                for (i in 0 until index.childCount) {
                    val ch = index.getChildAt(i) as TextView
                    val hit = e.y >= ch.top && e.y < ch.bottom
                    ch.setTextColor(if (hit) Holo.CYAN else Holo.SOFT)
                    ch.textSize = if (hit) 15f else 11f
                    if (hit) {
                        val pos = headerPos[ch.tag as String]
                        if (pos != null) list.setSelection(pos)
                    }
                }
            } else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                for (i in 0 until index.childCount) {
                    val ch = index.getChildAt(i) as TextView
                    ch.setTextColor(Holo.SOFT)
                    ch.textSize = 11f
                }
            }
            true
        }
    }

    fun show() {
        search.setText("")
        rebuild()
        host.visibility = View.VISIBLE
        host.alpha = 0f
        host.translationY = 0f
        host.pivotY = host.height.toFloat().coerceAtLeast(1f)
        host.scaleY = 0.03f
        host.scaleX = 0.9f
        host.animate().alpha(1f).scaleY(1f).scaleX(1f)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
            .setDuration(280).start()
        list.setSelection(0)
        a.onPanelVisibilityChanged()
    }

    fun hide() {
        a.hideKeyboard(search)
        host.visibility = View.GONE
        a.onPanelVisibilityChanged()
    }

    private fun buildChips(apps: List<AppEntry>) {
        chipRow.removeAllViews()
        val counts = apps.groupingBy { it.cat }.eachCount()
        val folders = MegaLogic.decodeFolders(a.prefs.folders)
        val dynamic = ArrayList<Pair<String, String>>()
        dynamic.add("WSZYSTKIE" to "WSZYSTKIE")
        val pinnedCount = apps.count { it.key in a.prefs.pinnedApps }
        if (pinnedCount > 0) dynamic.add("PRZYPIĘTE" to "★ PRZYPIĘTE")
        for (folder in folders) dynamic.add("FOLDER:${folder.name}" to "▣ ${folder.name.uppercase(Locale.ROOT)}")
        for (c in catOrder.drop(1)) dynamic.add(c to c)
        for ((c, label) in dynamic) {
            val n = when {
                c == "WSZYSTKIE" -> apps.size
                c == "PRZYPIĘTE" -> pinnedCount
                c.startsWith("FOLDER:") -> {
                    val folder = folders.firstOrNull { it.name == c.removePrefix("FOLDER:") }
                    apps.count { it.key in (folder?.appKeys ?: emptyList()) }
                }
                else -> counts[c] ?: 0
            }
            if (n == 0) continue
            val sel = c == cat
            val chip = Holo.label(a, "$label  $n", 12f, if (sel) Holo.WHITE else Holo.SOFT).apply {
                background = Holo.frame(a, if (sel) 0x44 else 0x0C, if (sel) Holo.CYAN else Holo.LINE)
                setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7))
                setOnClickListener {
                    cat = c
                    rebuild()
                    list.setSelection(0)
                }
            }
            val lp = LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP)
            lp.marginEnd = a.dp(8)
            chipRow.addView(chip, lp)
        }
    }

    private fun letterOf(label: String): String {
        val ch = label.trim().firstOrNull()?.uppercaseChar() ?: '#'
        return if (ch.isLetter()) ch.toString() else "#"
    }

    fun rebuild() {
        val q = search.text.toString().trim().lowercase(Locale.ROOT)
        val hidden = a.prefs.hidden
        val allVisible = a.apps.filter { it.key !in hidden }
        buildChips(allVisible)
        val visible = if (q.isNotEmpty() || cat == "WSZYSTKIE") {
            allVisible
        } else if (cat == "PRZYPIĘTE") {
            val order = a.prefs.pinnedApps
            allVisible.filter { it.key in order }.sortedBy { order.indexOf(it.key) }
        } else if (cat.startsWith("FOLDER:")) {
            val folder = MegaLogic.decodeFolders(a.prefs.folders)
                .firstOrNull { it.name == cat.removePrefix("FOLDER:") }
            val keys = folder?.appKeys ?: emptyList()
            allVisible.filter { it.key in keys }.sortedBy { keys.indexOf(it.key) }
        } else {
            allVisible.filter { it.cat == cat }
        }
        val out = ArrayList<Row>()
        headerPos.clear()

        if (q.isNotEmpty()) {
            val found = visible.filter { it.label.lowercase(Locale.ROOT).contains(q) }
                .sortedWith(Comparator { x, y ->
                    val sx = if (x.label.lowercase(Locale.ROOT).startsWith(q)) 0 else 1
                    val sy = if (y.label.lowercase(Locale.ROOT).startsWith(q)) 0 else 1
                    if (sx != sy) sx - sy else a.prefs.count(y.key) - a.prefs.count(x.key)
                })
            out.add(Row.Header(if (found.isEmpty()) "BRAK WYNIKÓW" else "WYNIKI: ${found.size}  (enter = otwórz pierwszą)"))
            found.chunked(COLS).forEach { out.add(Row.Apps(it)) }
        } else {
            if (cat == "WSZYSTKIE") {
                val pinnedOrder = a.prefs.pinnedApps
                val pinned = visible.filter { it.key in pinnedOrder }.sortedBy { pinnedOrder.indexOf(it.key) }
                if (pinned.isNotEmpty()) {
                    headerPos["★"] = out.size
                    out.add(Row.Header("★ PRZYPIĘTE"))
                    pinned.chunked(COLS).forEach { out.add(Row.Apps(it)) }
                }
                for (folder in MegaLogic.decodeFolders(a.prefs.folders)) {
                    val folderApps = visible.filter { it.key in folder.appKeys }
                        .sortedBy { folder.appKeys.indexOf(it.key) }
                    if (folderApps.isNotEmpty()) {
                        out.add(Row.Header("▣ FOLDER: ${folder.name.uppercase(Locale.ROOT)}"))
                        folderApps.chunked(COLS).forEach { out.add(Row.Apps(it)) }
                    }
                }
            }
            val freq = if (cat != "WSZYSTKIE") emptyList() else visible.filter { a.prefs.count(it.key) > 0 }
                .sortedByDescending { a.prefs.count(it.key) }
                .take(8)
            if (freq.isNotEmpty()) {
                headerPos["★"] = out.size
                out.add(Row.Header("★ NAJCZĘŚCIEJ UŻYWANE"))
                freq.chunked(COLS).forEach { out.add(Row.Apps(it)) }
            }
            val grouped = LinkedHashMap<String, MutableList<AppEntry>>()
            for (app in visible) grouped.getOrPut(letterOf(app.label)) { ArrayList() }.add(app)
            for ((letter, group) in grouped) {
                headerPos[letter] = out.size
                out.add(Row.Header(letter))
                group.chunked(COLS).forEach { out.add(Row.Apps(it)) }
            }
        }

        rows = out
        adapter.notifyDataSetChanged()

        index.removeAllViews()
        if (q.isEmpty()) {
            for (key in headerPos.keys) {
                val tv = Holo.label(a, key, 11f, Holo.SOFT).apply {
                    gravity = Gravity.CENTER
                    tag = key
                    setPadding(0, a.dp(1), 0, a.dp(1))
                }
                index.addView(tv, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
            }
        }

        footer.text = if (hidden.isEmpty()) {
            "przytrzymaj ikonę: orbita / przypnij / folder / ukryj"
        } else {
            "przytrzymaj ikonę: opcje   |   ukryte: ${hidden.size} ›"
        }
    }

    private fun makeAppRow(): LinearLayout {
        val ll = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        repeat(COLS) {
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(a.dp(4), a.dp(8), a.dp(4), a.dp(8))
                isClickable = true
                isLongClickable = true
            }
            val iv = ImageView(a)
            cell.addView(iv, LinearLayout.LayoutParams(a.dp(50), a.dp(50)))
            val tv = Holo.label(a, "", 11f, Holo.SOFT).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, a.dp(5), 0, 0)
            }
            cell.addView(tv, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
            ll.addView(cell, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        }
        return ll
    }

    private fun bindCell(cell: LinearLayout, app: AppEntry) {
        (cell.getChildAt(0) as ImageView).setImageBitmap(a.icons[app.key])
        (cell.getChildAt(1) as TextView).text =
            if (app.key in a.prefs.pinnedApps) "★ " + app.label else app.label
        cell.setOnClickListener { a.launch(app) }
        cell.setOnLongClickListener {
            a.showAppMenu(app)
            true
        }
    }

    inner class RowAdapter : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int = if (rows[position] is Row.Header) 0 else 1
        override fun isEnabled(position: Int): Boolean = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            return when (val row = rows[position]) {
                is Row.Header -> {
                    val tv = (convertView as? TextView) ?: Holo.label(a, "", 13f, Holo.SOFT).apply {
                        setPadding(a.dp(6), a.dp(14), 0, a.dp(2))
                    }
                    tv.text = "// " + row.title
                    tv
                }
                is Row.Apps -> {
                    val ll = (convertView as? LinearLayout) ?: makeAppRow()
                    for (i in 0 until COLS) {
                        val cell = ll.getChildAt(i) as LinearLayout
                        if (i < row.apps.size) {
                            bindCell(cell, row.apps[i])
                            cell.visibility = View.VISIBLE
                        } else {
                            cell.visibility = View.INVISIBLE
                        }
                    }
                    ll
                }
            }
        }
    }
}
