package com.originos.launcher

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

class MainActivity : Activity() {

    companion object {
        const val REQ_BIND = 101
        const val REQ_CONFIG = 102
    }

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var store: HomeStore
    private lateinit var pal: Palette
    private lateinit var host: AppWidgetHost
    private lateinit var awm: AppWidgetManager
    private lateinit var gestures: GestureDetector

    private lateinit var root: FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var pager: ViewPager2
    private lateinit var dots: LinearLayout
    private lateinit var dockView: LinearLayout
    private lateinit var drawer: LinearLayout
    private lateinit var drawerSearch: EditText
    private lateinit var drawerList: RecyclerView
    private lateinit var drawerAdapter: AppGridAdapter

    private var apps: List<AppItem> = emptyList()
    private var byPkg: Map<String, AppItem> = emptyMap()
    private var query = ""
    private var drawerOpen = false
    private var launched = false
    private var pendingWidgetId = -1
    private var pendingPage = 0

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("origin", Context.MODE_PRIVATE)
        store = HomeStore(prefs)
        store.load()

        val dark = when (prefs.getInt("theme_mode", 0)) {
            1 -> false
            2 -> true
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
        pal = Palette(dark, prefs.getInt("accent", 0xFF3D7BFF.toInt()))
        host = AppWidgetHost(this, 1024)
        awm = AppWidgetManager.getInstance(this)

        buildUi()

        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.y - e1.y
                val dx = e2.x - e1.x
                if (abs(dy) < abs(dx) * 1.5f || abs(dy) < dp(80)) return false
                if (!drawerOpen && dy < 0) {
                    openDrawer()
                    return true
                }
                if (!drawerOpen && dy > 0) {
                    expandShade()
                    return true
                }
                if (drawerOpen && dy > 0 && !drawerList.canScrollVertically(-1)) {
                    closeDrawer()
                    return true
                }
                return false
            }
        })
    }

    override fun onStart() {
        super.onStart()
        try { host.startListening() } catch (e: Exception) { }
    }

    override fun onStop() {
        super.onStop()
        try { host.stopListening() } catch (e: Exception) { }
    }

    override fun onResume() {
        super.onResume()
        load()
        if (launched) {
            launched = false
            // spring-back "close app" animation
            content.scaleX = 0.92f
            content.scaleY = 0.92f
            content.alpha = 0.4f
            content.springTo(DynamicAnimation.SCALE_X, 1f)
            content.springTo(DynamicAnimation.SCALE_Y, 1f)
            content.animate().alpha(1f).setDuration(220).start()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (drawerOpen) closeDrawer() else pager.setCurrentItem(0, true)
    }

    override fun onBackPressed() {
        if (drawerOpen) closeDrawer()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        gestures.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi() {
        root = FrameLayout(this)
        root.addView(View(this).apply { setBackgroundColor(pal.scrim) }, FrameLayout.LayoutParams(MATCH, MATCH))

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        pager = ViewPager2(this).apply {
            adapter = PagesAdapter()
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) = updateDots()
            })
        }
        content.addView(pager, LinearLayout.LayoutParams(MATCH, 0, 1f))
        dots = LinearLayout(this).apply { gravity = Gravity.CENTER }
        content.addView(dots, LinearLayout.LayoutParams(MATCH, dp(20)))
        dockView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(pal.dockBg, dp(30).toFloat())
            setPadding(dp(8), dp(10), dp(8), dp(10))
        }
        content.addView(dockView, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            setMargins(dp(14), dp(4), dp(14), dp(10))
        })
        root.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))

        // App drawer overlay
        drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            background = ColorDrawable(pal.panel)
            visibility = View.GONE
            isClickable = true
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        drawerSearch = EditText(this).apply {
            hint = "Search apps"
            setHintTextColor(pal.sub)
            setTextColor(pal.text)
            setSingleLine()
            background = rounded(pal.field, dp(24).toFloat())
            setPadding(dp(18), dp(10), dp(18), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim()?.lowercase(Locale.getDefault()) ?: ""
                    applyDrawerFilter()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        drawer.addView(drawerSearch, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        drawerAdapter = AppGridAdapter(
            onClick = { item, v -> launch(item, v) },
            onLong = { item -> showDrawerMenu(item) }
        )
        drawerList = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 4)
            adapter = drawerAdapter
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        drawer.addView(drawerList, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(drawer, FrameLayout.LayoutParams(MATCH, MATCH))

        setContentView(root)
    }

    private fun clockHeader(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(12), dp(8), dp(16))
        addView(TextClock(context).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = 60f
            setTextColor(pal.text)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        })
        addView(TextClock(context).apply {
            format12Hour = "EEEE, d MMMM"
            format24Hour = "EEEE, d MMMM"
            textSize = 16f
            setTextColor(pal.sub)
        })
    }

    private fun labelView(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(pal.text)
        textSize = 11.5f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        if (pal.dark) setShadowLayer(4f, 0f, 1f, 0x99000000.toInt())
    }

    private fun appCell(item: AppItem, label: Boolean): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }
        box.addView(iconView(item.icon, 54), LinearLayout.LayoutParams(dp(54), dp(54)))
        if (label) box.addView(labelView(item.label), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(5) })
        box.pressEffect()
        return box
    }

    private fun folderCell(f: Entry.Folder): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }
        box.addView(folderGlyph(f.pkgs.mapNotNull { byPkg[it] }, 54, pal.folderBg), LinearLayout.LayoutParams(dp(54), dp(54)))
        box.addView(labelView(f.name), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(5) })
        box.pressEffect()
        return box
    }

    private fun updateDots() {
        dots.removeAllViews()
        val cur = pager.currentItem
        for (i in store.pages.indices) {
            val d = View(this).apply {
                background = rounded(if (i == cur) pal.accent else pal.sub, dp(4).toFloat())
            }
            dots.addView(d, LinearLayout.LayoutParams(dp(if (i == cur) 14 else 6), dp(6)).apply {
                setMargins(dp(3), 0, dp(3), 0)
            })
        }
    }

    private fun renderDock() {
        dockView.removeAllViews()
        val items = store.dock.mapNotNull { byPkg[it] }.take(5)
        for (item in items) {
            val cell = FrameLayout(this)
            val icon = iconView(item.icon, 56)
            icon.pressEffect()
            icon.setOnClickListener { launch(item, it) }
            icon.setOnLongClickListener { showDockMenu(item); true }
            cell.addView(icon, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
            dockView.addView(cell, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        dockView.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
    }

    // ---------------------------------------------------------------- data

    private fun load() {
        val pm = packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = pm.queryIntentActivities(main, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map {
                val pkg = it.activityInfo.packageName
                AppItem(
                    label = it.loadLabel(pm).toString(),
                    pkg = pkg,
                    intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        .setClassName(pkg, it.activityInfo.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    icon = it.loadIcon(pm)
                )
            }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
        byPkg = apps.associateBy { it.pkg }

        if (apps.isNotEmpty()) {
            if (store.isFresh) store.pages[0].addAll(apps.take(8).map { Entry.App(it.pkg) })
            store.prune(byPkg.keys)
            store.save()
        }
        pager.adapter?.notifyDataSetChanged()
        updateDots()
        renderDock()
        applyDrawerFilter()
    }

    private fun applyDrawerFilter() {
        drawerAdapter.data =
            if (query.isEmpty()) apps else apps.filter { it.label.lowercase(Locale.getDefault()).contains(query) }
    }

    private fun refreshHome() {
        store.save()
        pager.adapter?.notifyDataSetChanged()
        updateDots()
        renderDock()
    }

    // ---------------------------------------------------------------- actions

    private fun launch(item: AppItem, v: View) {
        try {
            launched = true
            if (drawerOpen) {
                drawerOpen = false
                drawer.visibility = View.GONE
            }
            val o = ActivityOptions.makeScaleUpAnimation(v, 0, 0, v.width, v.height)
            startActivity(item.intent, o.toBundle())
        } catch (e: Exception) {
            launched = false
            toast("Can't open ${item.label}")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun appInfo(pkg: String) =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))

    private fun uninstall(pkg: String) =
        startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))

    private fun expandShade() {
        try {
            val sb = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sb)
        } catch (e: Exception) {
            // not available on this device
        }
    }

    private fun openDrawer() {
        drawerOpen = true
        drawer.visibility = View.VISIBLE
        drawer.translationY = root.height.toFloat()
        drawer.springTo(
            DynamicAnimation.TRANSLATION_Y, 0f,
            SpringForce.STIFFNESS_LOW, SpringForce.DAMPING_RATIO_NO_BOUNCY
        )
    }

    private fun closeDrawer() {
        drawerOpen = false
        drawerSearch.setText("")
        drawerSearch.clearFocus()
        val a = drawer.springTo(
            DynamicAnimation.TRANSLATION_Y, root.height.toFloat(),
            SpringForce.STIFFNESS_LOW, SpringForce.DAMPING_RATIO_NO_BOUNCY
        )
        a.addEndListener { _, _, _, _ -> if (!drawerOpen) drawer.visibility = View.GONE }
    }

    // ---------------------------------------------------------------- menus

    private fun menu(title: String, options: Array<String>, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(options) { _, i -> onPick(i) }.show()
    }

    private fun askName(title: String, initial: String, onName: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            setSingleLine()
        }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("OK") { _, _ ->
                val n = input.text.toString().trim()
                if (n.isNotEmpty()) onName(n)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showDrawerMenu(item: AppItem) {
        menu(item.label, arrayOf("Add to home", "Add to dock", "App info", "Uninstall")) {
            when (it) {
                0 -> {
                    if (store.isOnHome(item.pkg)) toast("Already on home") else {
                        store.pages[pager.currentItem].add(Entry.App(item.pkg))
                        refreshHome()
                        closeDrawer()
                    }
                }
                1 -> addToDock(item.pkg)
                2 -> appInfo(item.pkg)
                3 -> uninstall(item.pkg)
            }
        }
    }

    private fun addToDock(pkg: String) {
        if (pkg in store.dock) return
        if (store.dock.size >= 5) { toast("Dock is full"); return }
        store.dock.add(pkg)
        refreshHome()
    }

    private fun showDockMenu(item: AppItem) {
        menu(item.label, arrayOf("Remove from dock", "App info")) {
            when (it) {
                0 -> { store.dock.remove(item.pkg); refreshHome() }
                1 -> appInfo(item.pkg)
            }
        }
    }

    private fun showHomeAppMenu(page: Int, e: Entry.App, item: AppItem) {
        menu(item.label, arrayOf("Move to folder", "Add to dock", "Remove from home", "App info", "Uninstall")) {
            when (it) {
                0 -> moveToFolder(page, e)
                1 -> addToDock(item.pkg)
                2 -> { store.pages[page].remove(e); refreshHome() }
                3 -> appInfo(item.pkg)
                4 -> uninstall(item.pkg)
            }
        }
    }

    private fun moveToFolder(page: Int, e: Entry.App) {
        val folders = store.pages[page].filterIsInstance<Entry.Folder>()
        val names = folders.map { it.name } + "New folder…"
        menu("Move to folder", names.toTypedArray()) { i ->
            if (i < folders.size) {
                store.pages[page].remove(e)
                folders[i].pkgs.add(e.pkg)
                refreshHome()
            } else {
                askName("Folder name", "Folder") { name ->
                    val idx = store.pages[page].indexOf(e)
                    if (idx >= 0) {
                        store.pages[page][idx] = Entry.Folder(name, mutableListOf(e.pkg))
                        refreshHome()
                    }
                }
            }
        }
    }

    private fun showFolder(page: Int, f: Entry.Folder) {
        var dlg: AlertDialog? = null
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(16), dp(14), dp(14))
        }
        box.addView(TextView(this).apply {
            text = f.name
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(pal.text)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        val adapter = AppGridAdapter(
            onClick = { item, v -> dlg?.dismiss(); launch(item, v) },
            onLong = { item ->
                menu(item.label, arrayOf("Remove from folder", "App info")) {
                    if (it == 0) {
                        f.pkgs.remove(item.pkg)
                        store.pages[page].add(Entry.App(item.pkg))
                        if (f.pkgs.isEmpty()) store.pages[page].remove(f)
                        dlg?.dismiss()
                        refreshHome()
                    } else appInfo(item.pkg)
                }
            }
        )
        adapter.data = f.pkgs.mapNotNull { byPkg[it] }
        box.addView(RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 4)
            this.adapter = adapter
        })
        dlg = AlertDialog.Builder(this).setView(box).create()
        dlg.window?.setBackgroundDrawable(rounded(pal.panel, dp(28).toFloat()))
        dlg.show()
    }

    private fun showFolderMenu(page: Int, f: Entry.Folder) {
        menu(f.name, arrayOf("Rename", "Dissolve folder")) {
            when (it) {
                0 -> askName("Rename folder", f.name) { n -> f.name = n; refreshHome() }
                1 -> {
                    val idx = store.pages[page].indexOf(f)
                    if (idx >= 0) {
                        store.pages[page].removeAt(idx)
                        store.pages[page].addAll(idx, f.pkgs.map { p -> Entry.App(p) })
                        refreshHome()
                    }
                }
            }
        }
    }

    private fun showPageMenu(page: Int) {
        menu("Home screen", arrayOf("Add widget", "Add new page", "Remove this page", "Settings")) {
            when (it) {
                0 -> pickWidget(page)
                1 -> {
                    store.pages.add(mutableListOf())
                    refreshHome()
                    pager.setCurrentItem(store.pages.size - 1, true)
                }
                2 -> {
                    if (store.pages.size <= 1) toast("Can't remove the only page") else {
                        for (e in store.pages[page]) if (e is Entry.Widget) host.deleteAppWidgetId(e.id)
                        store.pages.removeAt(page)
                        refreshHome()
                    }
                }
                3 -> showSettings()
            }
        }
    }

    private fun showSettings() {
        menu("Settings", arrayOf("Theme (system / light / dark)", "Accent colour", "Reset home layout")) {
            when (it) {
                0 -> AlertDialog.Builder(this).setTitle("Theme")
                    .setSingleChoiceItems(arrayOf("System", "Light", "Dark"), prefs.getInt("theme_mode", 0)) { d, i ->
                        prefs.edit().putInt("theme_mode", i).apply()
                        d.dismiss()
                        recreate()
                    }.show()
                1 -> {
                    val names = arrayOf("Blue", "Green", "Orange", "Pink", "Purple")
                    val colors = intArrayOf(0xFF3D7BFF.toInt(), 0xFF2EB872.toInt(), 0xFFFF8A2B.toInt(), 0xFFFF4F8B.toInt(), 0xFF8E5BFF.toInt())
                    menu("Accent colour", names) { i ->
                        prefs.edit().putInt("accent", colors[i]).apply()
                        recreate()
                    }
                }
                2 -> AlertDialog.Builder(this).setTitle("Reset home layout?")
                    .setPositiveButton("Reset") { _, _ ->
                        try { host.deleteHost() } catch (e: Exception) { }
                        prefs.edit().remove(HomeStore.KEY).apply()
                        recreate()
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        }
    }

    // ---------------------------------------------------------------- widgets

    private fun pickWidget(page: Int) {
        val pm = packageManager
        val providers = awm.installedProviders.sortedBy { it.loadLabel(pm).lowercase(Locale.getDefault()) }
        if (providers.isEmpty()) { toast("No widgets available"); return }
        val labels = providers.map { it.loadLabel(pm) }.toTypedArray()
        menu("Add widget", labels) { i ->
            pendingPage = page
            startAddWidget(providers[i])
        }
    }

    private fun startAddWidget(info: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        pendingWidgetId = id
        if (awm.bindAppWidgetIdIfAllowed(id, info.provider)) {
            configureOrFinish(id, info)
        } else {
            val i = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            startActivityForResult(i, REQ_BIND)
        }
    }

    private fun configureOrFinish(id: Int, info: AppWidgetProviderInfo) {
        if (info.configure != null) {
            try {
                host.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null)
            } catch (e: Exception) {
                finishAddWidget(id)
            }
        } else finishAddWidget(id)
    }

    private fun finishAddWidget(id: Int) {
        val page = pendingPage.coerceIn(0, store.pages.size - 1)
        store.pages[page].add(Entry.Widget(id))
        pendingWidgetId = -1
        refreshHome()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val id = pendingWidgetId
        if (id < 0) return
        when (requestCode) {
            REQ_BIND -> {
                val info = awm.getAppWidgetInfo(id)
                if (resultCode == RESULT_OK && info != null) configureOrFinish(id, info)
                else { host.deleteAppWidgetId(id); pendingWidgetId = -1 }
            }
            REQ_CONFIG -> {
                if (resultCode == RESULT_OK) finishAddWidget(id)
                else { host.deleteAppWidgetId(id); pendingWidgetId = -1 }
            }
        }
    }

    // ---------------------------------------------------------------- adapters

    inner class PageVH(val rv: RecyclerView) : RecyclerView.ViewHolder(rv)

    inner class PagesAdapter : RecyclerView.Adapter<PageVH>() {
        override fun getItemCount() = store.pages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageVH {
            val rv = RecyclerView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(MATCH, MATCH)
                overScrollMode = View.OVER_SCROLL_NEVER
                setPadding(dp(12), 0, dp(12), 0)
                clipToPadding = false
                layoutManager = GridLayoutManager(parent.context, 4)
            }
            return PageVH(rv)
        }

        override fun onBindViewHolder(holder: PageVH, position: Int) {
            val a = HomeAdapter(position)
            (holder.rv.layoutManager as GridLayoutManager).spanSizeLookup =
                object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(p: Int): Int {
                        val t = a.typeOf(p)
                        return if (t == 0 || t == 3) 4 else 1
                    }
                }
            holder.rv.adapter = a
            holder.rv.setOnLongClickListener { showPageMenu(position); true }
        }
    }

    inner class HomeAdapter(private val page: Int) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val off = if (page == 0) 1 else 0

        fun typeOf(pos: Int): Int {
            if (pos < off) return 0
            return when (store.pages[page][pos - off]) {
                is Entry.App -> 1
                is Entry.Folder -> 2
                is Entry.Widget -> 3
            }
        }

        override fun getItemCount() = store.pages[page].size + off
        override fun getItemViewType(position: Int) = typeOf(position)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val frame = FrameLayout(parent.context)
            frame.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            return object : RecyclerView.ViewHolder(frame) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val frame = holder.itemView as FrameLayout
            frame.removeAllViews()
            when (typeOf(position)) {
                0 -> frame.addView(clockHeader(), FrameLayout.LayoutParams(MATCH, WRAP))
                1 -> {
                    val e = store.pages[page][position - off] as Entry.App
                    val item = byPkg[e.pkg] ?: return
                    val cell = appCell(item, true)
                    cell.setOnClickListener { launch(item, it) }
                    cell.setOnLongClickListener { showHomeAppMenu(page, e, item); true }
                    frame.addView(cell, FrameLayout.LayoutParams(MATCH, WRAP))
                }
                2 -> {
                    val f = store.pages[page][position - off] as Entry.Folder
                    val cell = folderCell(f)
                    cell.setOnClickListener { showFolder(page, f) }
                    cell.setOnLongClickListener { showFolderMenu(page, f); true }
                    frame.addView(cell, FrameLayout.LayoutParams(MATCH, WRAP))
                }
                3 -> {
                    val w = store.pages[page][position - off] as Entry.Widget
                    val info = awm.getAppWidgetInfo(w.id) ?: return
                    val hv = host.createView(this@MainActivity, w.id, info)
                    hv.setAppWidget(w.id, info)
                    hv.setOnLongClickListener {
                        menu("Widget", arrayOf("Remove widget")) {
                            host.deleteAppWidgetId(w.id)
                            store.pages[page].remove(w)
                            refreshHome()
                        }
                        true
                    }
                    frame.addView(hv, FrameLayout.LayoutParams(MATCH, max(info.minHeight, dp(80))))
                }
            }
        }
    }

    inner class AppGridAdapter(
        private val onClick: (AppItem, View) -> Unit,
        private val onLong: (AppItem) -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        var data: List<AppItem> = emptyList()
            set(v) {
                field = v
                notifyDataSetChanged()
            }

        override fun getItemCount() = data.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val frame = FrameLayout(parent.context)
            frame.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            return object : RecyclerView.ViewHolder(frame) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = data[position]
            val frame = holder.itemView as FrameLayout
            frame.removeAllViews()
            val cell = appCell(item, true)
            cell.setOnClickListener { onClick(item, it) }
            cell.setOnLongClickListener { onLong(item); true }
            frame.addView(cell, FrameLayout.LayoutParams(MATCH, WRAP))
        }
    }
}
