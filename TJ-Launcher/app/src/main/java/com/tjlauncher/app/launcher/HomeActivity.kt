package com.tjlauncher.app.launcher

import android.app.*
import android.appwidget.*
import android.content.*
import android.content.pm.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.view.accessibility.AccessibilityManager
import android.widget.*
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.tjlauncher.app.*
import com.tjlauncher.app.core.*
import com.tjlauncher.app.diagnostics.Diagnostics
import com.tjlauncher.app.settings_backup.SettingsActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs

class HomeActivity : BaseActivity() {
    private data class App(val key: String, val name: String, val info: LauncherActivityInfo)
    private val executor = Executors.newSingleThreadExecutor()
    private val icons = android.util.LruCache<String, LauncherIcon>(512)
    private val iconVersions = ConcurrentHashMap<String, Long>()
    private val iconGeneration = AtomicLong()
    private val iconLoads = Executors.newFixedThreadPool(2)
    private val prefetch = Executors.newSingleThreadScheduledExecutor { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "launcher-icon-prefetch")
    }
    private val warmSession = AtomicLong()
    private data class IconRequest(val key: String, val generation: Long, val version: Long)
    private val loading = ConcurrentHashMap<IconRequest, java.util.concurrent.CompletableFuture<LauncherIcon?>>()
    private val readiness = java.util.WeakHashMap<ImageView, Boolean>()
    private var readyStart = SystemClock.elapsedRealtime()
    private var readyPage = -1
    private var readyWatch: ViewTreeObserver.OnPreDrawListener? = null
    private var direction = 1
    private var currentIconPack = ""
    private var refreshRunning = false
    private var refreshAgain = false
    private val confirmedRemovals = mutableSetOf<Pair<String, UserHandle>>()
    private val changedPackages = mutableSetOf<Pair<String, UserHandle>>()
    private var iconRevision = -1L
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var appsApi: LauncherApps
    private lateinit var users: UserManager
    private lateinit var host: AppWidgetHost
    private lateinit var widgetManager: AppWidgetManager
    private var apps = emptyList<App>()
    private var homeLayer: LinearLayout? = null
    private var drawerLayer: FrameLayout? = null
    private val root: View? get() = if (applications) drawerLayer else homeLayer
    // A drag belongs to this view, not to a transient drawer tile or page.
    private var launcherMount: FrameLayout? = null
    private val drawerDropZones = java.util.WeakHashMap<View, DrawerDropZone>()
    private var hiddenSource: View? = null
    private var activeDrawerDrag: DrawerDrag? = null
    private var drawerDragEdge = 0
    private var repeatingTurn = false
    private var dragX = 0
    private var dragY = 0
    private var temporaryPage = false
    private var dockDragEdge = 0
    private val turnDock = object : Runnable {
        override fun run() {
            if (activeDrawerDrag == null || dockDragEdge == 0 || dockDragEdge != currentDockEdge()) {
                setDockEdge(0)
                return
            }
            switchDock(dockDragEdge, dragging = true)
            handler.postDelayed(this, 650L)
        }
    }

    private fun currentDockEdge(): Int {
        val bounds = dockContainer?.let(::onScreen) ?: return 0
        if (dragY !in bounds.top until bounds.bottom) return 0
        return dockEdgeStep(dragX - bounds.left, bounds.width(), dp(48), dockPages())
    }

    private fun setDockEdge(step: Int) {
        if (step == dockDragEdge) return
        handler.removeCallbacks(turnDock)
        dockDragEdge = step
        if (step != 0) handler.postDelayed(turnDock, 400L)
    }

    private fun canExtend(source: DrawerDrag): Boolean {
        val moving = selection?.items?.mapNotNull { it.id }?.toSet() ?: setOfNotNull(source.id)
        val external = source.id == null || layoutCache.any { it.optString("id") == source.id && isDockItem(it) }
        val last = layoutCache.filter { location(it, pages - 1, false) }.mapTo(hashSetOf()) { it.optString("id") }
        return canExtendDrag(pages, temporaryPage, external, last, moving)
    }

    private val turnDrawerDragPage = object : Runnable {
        override fun run() {
            val pager = homePager ?: return
            val step = drawerDragEdge
            val target = pager.currentItem + step
            val source = activeDrawerDrag ?: return
            if (step == 1 && target == pages && canExtend(source)) {
                cancelHover()
                pagerAnimation?.cancel()
                temporaryPage = true
                pages++
                homePages?.notifyItemInserted(target)
                pager.setCurrentItem(target, true)
                clearDrawerDragEdge()
                return
            }
            if (step == 0 || target !in 0 until pages) {
                drawerDragEdge = 0
                return
            }
            cancelHover()
            pagerAnimation?.cancel()
            repeatingTurn = target + step in 0 until pages ||
                (step == 1 && target == pages - 1 && canExtend(source))
            pager.setCurrentItem(target, true)
            if (repeatingTurn) handler.postDelayed(this, if (step == 1 && target == pages - 1) 375L else 650L)
            else drawerDragEdge = 0
        }
    }
    private var badgesDue = false
    private var reloadDue = false
    private var pendingInventory: (() -> Unit)? = null
    internal fun canShowUpdate() = selection == null && !swiping() && activeDrawerDrag == null && choosing == null &&
        folderDialog == null && pickerDialog == null && !holdingTile && !drawerDragging

    private fun swiping() = homePager?.let { it.scrollState != ViewPager2.SCROLL_STATE_IDLE } == true
    private fun flushIdle() {
        if (isDestroyed || swiping()) return
        if (renderDue) { renderDue = false; render() }
        if (settingsDue) {
            settingsDue = false
            refreshSettings(iconsDue)
            iconsDue = false
        }
        if (activeDrawerDrag == null) pendingInventory?.also { pendingInventory = null }?.invoke()
        if (reloadDue) { reloadDue = false; reload() }
        if (badgesDue) refreshBadges()
        deferredWidgets.entries.map { it.key to it.value }.forEach { (slot, item) ->
            if (slot.isAttachedToWindow) replaceDeferredWidget(slot, item)
        }
        deferredSizes.entries.map { it.key to it.value }.forEach { (view,size) ->
            if (view.isAttachedToWindow) applyWidgetSize(view,size.first,size.second)
        }
        deferredSizes.clear()
        com.tjlauncher.app.updates.UpdatePrompts.refresh()
    }

    private var homePager: ViewPager2? = null
    private var homePages: HomePages? = null
    private var pageIndicator: PageIndicator? = null
    private var drawerList: RecyclerView? = null
    private var closingDrawer = false
    private var dockContainer: LinearLayout? = null
    private var drawerBackdrop: ImageView? = null
    private var drawerSearch: EditText? = null
    private var drawerStyle: List<Any?>? = null
    private var refreshFrequent: (() -> Unit)? = null
    private var pagerAnimation: android.animation.ValueAnimator? = null
    private var drawerRefresh: (() -> Unit)? = null
    private var jumpSection: ((String, Int) -> Unit)? = null
    private var importedTargets = emptyMap<String, JSONObject>()
    private var layoutCache = emptyList<JSONObject>()
        set(value) {
            field = value
            importedTargets = buildMap {
                value.forEach { item ->
                    val key = item.optString("key")
                    if (hasShortcutMetadata(key)) put(key, item)
                    item.optJSONObject("memberTargets")?.let { targets ->
                        targets.keys().forEach { member ->
                            targets.optJSONObject(member)?.let { put(member, it) }
                        }
                    }
                }
            }
        }
    private var settingsRevision = -1L
    private var renderedSettings = JSONObject()
    private var settingsDue = false
    private var iconsDue = false
    private var renderDue = false
    private val deferredWidgets = java.util.WeakHashMap<View, JSONObject>()
    private val deferredSizes = java.util.WeakHashMap<AppWidgetHostView, Pair<Int,Int>>()
    private var homeRevision = -1L
    private var inventoryLoaded = false
    private var displayedBadges = LauncherNotifications.badges
    private var appIndex = emptyMap<String, App>()
    private var iconPacks = emptySet<String>()
    private val a11y by lazy { getSystemService(AccessibilityManager::class.java) }
    private val exploration = AccessibilityManager.TouchExplorationStateChangeListener {
        homePager?.isUserInputEnabled = !applications
    }
    private fun screenReaderActive() = hasScreenReader()
    private var applications = false
    private var pages = 1
    private var page = 0
    private var dockPage = 0
    private var drawerScroll = 0
    private var activeTab = ""
    private var reconnecting: String? = null
    private var pendingWidget = AppWidgetManager.INVALID_APPWIDGET_ID
    private var pendingWidgetDock = false
    private var lastApp: String? = null
    private val readerFocus = ReaderFocus()
    private data class Origin(val page: Int, val dock: Int, val tab: String, val identity: String,
                              val drawer: Boolean, val x: Int, val y: Int)
    private var homeOrigin: Origin? = null
    private var drawerOrigin: Origin? = null
    private var folderOrigin: Origin? = null
    private var appOrigin: Origin? = null

    private fun TileColumn.origin(): Origin {
        val pos = IntArray(2)
        getLocationOnScreen(pos)
        return Origin(page,dockPage,activeTab,identity,applications,pos[0]+width/2,pos[1]+height/2)
    }

    private fun remember(tile: TileColumn) {
        if (folderDialog != null || tile.identity.isEmpty()) return
        val origin = tile.origin()
        if (applications) drawerOrigin = origin else homeOrigin = origin
    }

    private fun restoreFocus(origin: Origin?) {
        if (!screenReaderActive() || folderDialog != null || choosing != null) return
        val surface = root ?: return
        if (applications) {
            if (origin?.drawer != true) return
            val list = drawerList ?: return
            val adapter = list.adapter as? DrawerAdapter ?: return
            val grid = list.layoutManager as? GridLayoutManager ?: return
            if (activeTab != origin.tab) {
                activeTab = origin.tab
                drawerRefresh?.invoke()
            }
            var scrolled = false
            readerFocus.afterLayout(list) {
                if (drawerList !== list || list.hasPendingAdapterUpdates() || folderDialog != null) return@afterLayout null
                val position = adapter.currentList.indexOfFirst { it.identity == origin.identity }
                if (position < 0) return@afterLayout nearestTile(list,origin) ?: drawerSearch
                val tile = (list.findViewHolderForAdapterPosition(position) as? DrawerHolder)?.frame?.getChildAt(0)
                if (tile == null && !scrolled) {
                    scrolled = true
                    grid.scrollToPositionWithOffset(position,0)
                }
                tile
            }
        } else {
            val saved = origin?.takeIf { !it.drawer && it.page == page && it.dock == dockPage }
            readerFocus.afterLayout(surface) {
                if (root !== surface || folderDialog != null || swiping()) return@afterLayout null
                val visible = currentPageView() ?: return@afterLayout null
                val candidates = tiles(visible) + tiles(dockContainer)
                candidates.firstOrNull { it.identity == saved?.identity }
                    ?: saved?.let { point -> candidates.minByOrNull { distance(it,point) } }
                    ?: candidates.firstOrNull() ?: pageIndicator
            }
        }
    }

    private fun distance(tile: TileColumn, origin: Origin): Long {
        val pos = IntArray(2)
        tile.getLocationOnScreen(pos)
        val dx = pos[0].toLong()+tile.width/2-origin.x
        val dy = pos[1].toLong()+tile.height/2-origin.y
        return dx*dx + dy*dy
    }

    private fun nearestTile(parent: ViewGroup, origin: Origin) = tiles(parent).minByOrNull { distance(it,origin) }

    private fun tiles(parent: View?): List<TileColumn> = buildList {
        fun visit(view: View) {
            if (!view.isShown) return
            if (view is TileColumn) add(view)
            else if (view is ViewGroup && view !is AppWidgetHostView) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
        }
        parent?.let(::visit)
    }
    private var contentDrag = false
    private var holdingTile = false
    private var readerOwnsGesture = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var gestureX = 0f
    private var gestureY = 0f
    private var pointers = 1
    private var gestureFromBottom = false
    private var drawerAtTop = false
    private var drawerDragging = false
    private var lastTap = 0L
    private val unlockUntil = mutableMapOf<String, Long>()
    private val callback: LauncherApps.Callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            uninstallChecks.onPackageRemoved(packageName to user)
            confirmedRemovals.add(packageName to user)
            packagesChanged(listOf(packageName), user)
        }
        override fun onPackageAdded(packageName: String, user: UserHandle) {
            confirmedRemovals.remove(packageName to user)
            packagesChanged(listOf(packageName), user)
        }
        override fun onPackageChanged(packageName: String, user: UserHandle) = packagesChanged(listOf(packageName), user)
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            packagesChanged(packageNames.toList(), user)
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            packagesChanged(packageNames.toList(), user)
    }

    private val profileChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = reload()
    }

    private fun packagesChanged(names: List<String>, user: UserHandle) {
        if (names.isEmpty()) return
        changedPackages += names.map { it to user }
        Diagnostics.event("Apps", "Package callback count=${names.size}", names.joinToString())
        reload()
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        appsApi = getSystemService(LauncherApps::class.java)
        users = getSystemService(UserManager::class.java)
        host = AppWidgetHost(this, 174)
        runCatching { host.startListening() }.onFailure { Diagnostics.failure("Widget start", it) }
        observeWallpaper()
        widgetManager = AppWidgetManager.getInstance(this)
        pendingWidget = saved?.getInt("pendingWidget", -1) ?: -1
        pendingWidgetDock = saved?.getBoolean("pendingWidgetDock", false) ?: false
        reconnecting = saved?.getString("reconnecting")
        activeInstance = WeakReference(this)
        iconTarget = saved?.getString("iconTarget")
        restoreFolder = saved?.getString("folder")
        folderDrawer = saved?.getBoolean("folderDrawer") ?: false
        folderKey = saved?.getString("folderKey")
        if (restoreFolder != null) applications = folderDrawer
        pages = Store.int("pages", 1).coerceIn(1, 20)
        page = saved?.getInt("page") ?: Store.runtime.getInt("page", defaultPage())
        saved?.let { state ->
            activeTab = state.getString("tab").orEmpty()
            dockPage = state.getInt("dockPage")
            lastApp = state.getString("lastApp")
            applications = state.getBoolean("drawer",applications)
            fun origin(name: String, drawer: Boolean) = state.getString(name)?.let {
                Origin(page,dockPage,state.getString("${name}Tab").orEmpty(),it,drawer,state.getInt("${name}X"),state.getInt("${name}Y"))
            }
            homeOrigin = origin("homeOrigin",false)
            drawerOrigin = origin("drawerOrigin",true)
            appOrigin = if (applications) drawerOrigin else homeOrigin
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(profileChanges, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(profileChanges, filter)
        appsApi.registerCallback(callback)
        render()
        measureIcons(readyStart)
        if (saved == null && intent.action == AssistActivity.OPEN_ASSIST) handleAssist()
        else if (saved == null) com.tjlauncher.app.settings_backup.OnboardingActivity.begin(this)
    }

    override fun onStart() {
        super.onStart()
        a11y.addTouchExplorationStateChangeListener(exploration)
    }
    private var leftHome = false

    override fun onStop() {
        leftHome = true
        a11y.removeTouchExplorationStateChangeListener(exploration)
        super.onStop()
    }

    private val uninstallChecks = UninstallChecks<UserHandle>(
        schedule = { task, delay -> handler.postDelayed(task, delay) },
        cancel = { task -> handler.removeCallbacks(task) },
        missing = ::packageMissing,
        confirmed = { (name, user) -> callback.onPackageRemoved(name, user) }
    )

    override fun onResume() {
        val resumed = SystemClock.elapsedRealtime()
        super.onResume()
        LauncherNotifications.reconnectIfNeeded(this)
        leftHome = false
        if (!temporaryPage) pages = Store.int("pages", 1).coerceIn(1, 20)
        if (page !in 0 until pages) page = defaultPage()
        val closeDrawer = restoreFolder == null && folderDialog == null && lastApp != null && applications && Store.bool("drawerClose", false)
        val returning = lastApp != null
        if (closeDrawer) showHome(announce = false)
        else if (!applications) resetHomeInput()
        lastApp = null
        val revision = Store.runtime.getLong("iconRevision", 0)
        val pack = Store.text("iconPack")
        val iconsChanged = iconRevision != revision || currentIconPack != pack
        if (iconsChanged) {
            synchronized(icons) { iconGeneration.incrementAndGet(); icons.evictAll() }
            iconRevision = revision
            currentIconPack = pack
        }
        LauncherNotifications.onChange = { runOnUiThread { refreshBadges() } }
        folderDialog?.let { dialog ->
            folderKey?.let { key -> dialog.window?.decorView?.findViewWithTag<View>(key)?.let { focusFolder(dialog, it) } }
        }
        refreshSettings(iconsChanged)
        if (returning && folderDialog == null && restoreFolder == null) {
            restoreFocus(if (closeDrawer) homeOrigin else appOrigin)
            appOrigin = null
        }
        if (displayedBadges !== LauncherNotifications.badges) refreshBadges()
        // BaseActivity.onResume recreates this activity when the language changes.
        uninstallChecks.onResume()
        if (!inventoryLoaded && !refreshRunning && !reloadDue) reload()
        if (Diagnostics.enabled) launcherMount?.let {
            measureFrame(it, "Resume page=$page", resumed)
            if (inventoryLoaded && !applications && readyWatch == null) measureIcons(resumed)
        }
    }

    private fun refreshSettings(iconsChanged: Boolean) {
        if (swiping()) {
            settingsDue = true
            iconsDue = iconsDue || iconsChanged
            return
        }
        val changed = settingsRevision != Store.settingsRevision
        if (changed) {
            unlockUntil.clear()
            val next = Store.settings()
            val keys = (renderedSettings.keys().asSequence().toSet() + next.keys().asSequence().toSet())
                .filterTo(mutableSetOf()) { renderedSettings.opt(it) != next.opt(it) }
            if (keys.any { it in structuralSettings }) {
                render()
                if (iconsChanged) warmIcons(apps)
                return
            }
            renderedSettings = next
            settingsRevision = Store.settingsRevision
            if (drawerLayer != null && currentDrawerStyle() != drawerStyle) {
                discardDrawer()
                if (applications) drawer()
            }
            if (keys.any { it.startsWith("dock") || it in setOf("labelSize","labelLines","fontStyle","customFont") })
                rebuildDock()
            val labels = keys.any { it.startsWith("label") || it == "fontStyle" || it == "customFont" }
            val badges = keys.any { it.startsWith("badge") }
            val shape = keys.any { it == "iconShape" || it == "iconBack" || it == "styleLegacyIcons" }
            val folders = "folderCorner" in keys || "folderTitles" in keys
            if (labels || badges || shape || folders) {
                badgeTargets.entries.map { it.key to it.value }.forEach { (view,target) ->
                    if (labels || folders && target.folder) (view as? TileColumn)?.refreshLabel?.invoke()
                    if (folders && target.folder) (view as? TileColumn)?.refreshFolder?.invoke()
                    if (shape) (view as? TileColumn)?.refreshShape?.invoke()
                    if (badges) {
                        target.text.get()?.let { styleBadge(it) }
                        refreshBadge(view)
                    }
                }
            }
            applyWindow()
            updatePageChrome(page)
            drawerRefresh?.invoke()
        }
        if (homeRevision != Store.homeRevision) applyLayout(itemRows())
        if (iconsChanged && inventoryLoaded) {
            homePages?.updatePresentation()
            rebuildDock()
            drawerRefresh?.invoke()
            warmIcons(apps)
            measureIcons(SystemClock.elapsedRealtime())
        }
    }

    override fun onPause() {
        readerFocus.cancel()
        LauncherNotifications.onChange = null
        if (!temporaryPage && Store.runtime.getInt("page", -1) != page) Store.runtime.edit().putInt("page", page).apply()
        super.onPause()
    }

    override fun onSaveInstanceState(out: Bundle) {
        if (Diagnostics.enabled) android.util.Log.i("TJHomePerf", "Save page=$page")
        out.putInt("page", page.coerceAtMost(Store.int("pages", 1) - 1))
        out.putInt("dockPage",dockPage)
        out.putString("tab",activeTab)
        out.putString("lastApp",lastApp)
        out.putBoolean("drawer",applications)
        fun saveOrigin(name: String, point: Origin?) {
            if (point == null) return
            out.putString(name,point.identity)
            out.putInt("${name}X",point.x)
            out.putInt("${name}Y",point.y)
            out.putString("${name}Tab",point.tab)
        }
        saveOrigin("homeOrigin",homeOrigin)
        saveOrigin("drawerOrigin",drawerOrigin)
        out.putInt("pendingWidget", pendingWidget)
        out.putBoolean("pendingWidgetDock", pendingWidgetDock)
        out.putString("reconnecting", reconnecting)
        out.putString("iconTarget", iconTarget)
        out.putString("folder", folderId ?: restoreFolder)
        out.putBoolean("folderDrawer", folderDrawer)
        out.putString("folderKey", folderKey)
        super.onSaveInstanceState(out)
    }

    override fun onDestroy() {
        if (activeInstance?.get() === this) activeInstance = null
        runCatching { host.stopListening() }.onFailure { Diagnostics.failure("Widget stop", it) }
        stopWallpaperObserver?.invoke()
        discardDrawer()
        closeDropFolder()
        dragHost = null
        clearDrawerDragEdge()
        activeDrawerDrag = null
        pagerAnimation?.cancel()
        unregisterReceiver(profileChanges)
        uninstallChecks.clear()
        appsApi.unregisterCallback(callback)
        executor.shutdownNow()
        warmSession.incrementAndGet()
        iconLoads.shutdownNow()
        loading.values.forEach { it.complete(null) }
        prefetch.shutdownNow()
        folderDialog?.dismiss()
        pickerDialog?.dismiss()
        siteLoads.shutdownNow()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == AssistActivity.OPEN_ASSIST) {
            handleAssist()
            return
        }
        endSelection()
        val homePressed = intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)
        if ((leftHome || lastApp != null) && !homePressed) return
        if (homePressed && (leftHome || lastApp != null)) {
            appOrigin = homeOrigin
            if (!applications && folderDialog == null && choosing == null && pickerDialog == null) {
                resetHomeInput()
                return
            }
        }
        if (folderDialog != null || restoreFolder != null || pickerDialog != null || choosing != null) {
            restoreFolder = null
            folderDialog?.dismiss()
            pickerDialog?.dismiss()
            if (choosing != null) finishChoosing()
            showHome()
            return
        }
        when {
            applications -> showHome()
            page != defaultPage() && !Store.bool("keepPage") -> selectPage(defaultPage())
            else -> gesture("home")
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            selection != null -> endSelection()
            choosing != null -> finishChoosing()
            folderDialog != null -> folderDialog?.dismiss()
            applications -> closeDrawer()
            page != defaultPage() -> selectPage(defaultPage())
            else -> gesture("back")
        }
    }

    private fun defaultPage() = Store.int("defaultPage", 0).coerceIn(0, pages - 1)
    private fun locked() = Store.bool("homeLocked") || Store.runtime.getBoolean("temporaryLock", false)
    private fun settings(page: String = "") = startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("page", page))

    private fun reload() {
        if (executor.isShutdown) return
        if (swiping()) { reloadDue = true; return }
        if (refreshRunning) {
            refreshAgain = true
            return
        }
        refreshRunning = true
        // Imported shortcuts have synthetic keys. Only prune an import that previously
        // resolved to an installed app, never an unresolved entry from a restored profile.
        val imports = importedTargets.keys.filter { it.startsWith("import:") }
            .mapNotNull { key -> importedApp(key)?.let { key to it.key } }
        val confirmed = confirmedRemovals.toSet()
        val affected = changedPackages.toSet()
        changedPackages.clear()
        val started = SystemClock.elapsedRealtime()
        executor.execute {
            val inventory = runCatching {
                val candidates = itemRows().flatMap { listOf(it.optString("key")) + members(it) } + tabs().flatMap(::members)
                val profiles = users.userProfiles.associateBy { users.getSerialNumberForUser(it) }
                val successful = mutableSetOf<UserHandle>()
                val list = profiles.values.flatMap { profile ->
                    if (users.isQuietModeEnabled(profile)) emptyList() else runCatching {
                        appsApi.getActivityList(null, profile).orEmpty().also {
                            if (it.isNotEmpty()) successful += profile
                        }
                    }.onFailure { Diagnostics.failure("Apps", it) }.getOrDefault(emptyList())
                }.filterNot { (it.componentName.packageName to it.user) in confirmed }.map {
                    App("${users.getSerialNumberForUser(it.user)}:${it.componentName.flattenToShortString()}", it.label.toString(), it)
                }.distinctBy { it.key }
                val missing = findRemovedKeys(candidates + imports.map { it.second }, list, profiles, successful, confirmed)
                val removed = missing + imports.filter { it.second in missing }.map { it.first }
                val order = java.text.Collator.getInstance(language())
                val packs = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME").flatMap { action ->
                    @Suppress("DEPRECATION")
                    packageManager.queryIntentActivities(Intent(action), 0).map { it.activityInfo.packageName }
                }.toSet()
                Triple(list.sortedWith { first, second -> order.compare(first.name, second.name) }, removed, packs)
            }.onFailure { Diagnostics.failure("Apps", it) }.getOrNull()
            val applyInventory: () -> Unit = apply@{
                refreshRunning = false
                if (isDestroyed || isFinishing) return@apply
                inventory?.let { (list, removed, packs) ->
                    if (!confirmedRemovals.containsAll(confirmed)) return@let // Reinstalled during the scan.
                    confirmedRemovals.removeAll(confirmed)
                    if (list.isEmpty() && apps.isNotEmpty()) {
                        pruneRemovedApps(removed)
                        return@let
                    }
                    inventoryLoaded = list.isNotEmpty()
                    val dirty = apps.filter { (it.info.componentName.packageName to it.info.user) in affected }.map { it.key }
                    val keys = list.map { it.key }.toSet()
                    (dirty + appIndex.keys.minus(keys)).distinct().forEach(::invalidateIcon)
                    if (currentIconPack.isNotEmpty() && affected.any { it.first == currentIconPack }) {
                        synchronized(icons) { iconGeneration.incrementAndGet(); icons.evictAll() }
                    }
                    val presentationChanged = apps.map { it.key to it.name } != list.map { it.key to it.name } || dirty.isNotEmpty() ||
                        iconPacks != packs || affected.any { it.first == currentIconPack }
                    apps = list
                    appIndex = list.associateBy { it.key }
                    iconPacks = packs
                    icons.resize(maxOf(512, list.size + 64))
                    pruneRemovedApps(removed)
                    seedDock(list)
                    addNewApps(list)
                    warmIcons(list)
                    if (presentationChanged) {
                        drawerRefresh?.invoke()
                        homePages?.updatePresentation()
                        rebuildDock()
                    }
                    restoreFolder?.let { id ->
                        restoreFolder = null
                        (if (folderDrawer) tabs() else layoutCache).firstOrNull { it.optString("id") == id }
                            ?.let { openFolder(it, folderDrawer, folderKey) }
                    }
                    if (readyWatch == null) measureIcons(started)
                    Diagnostics.event("Apps", "Inventory: apps=${list.size}, cached=${icons.size()}, durationMs=${SystemClock.elapsedRealtime() - started}")
                }
                pendingAssist?.let { action ->
                    pendingAssist = null
                    if (!leftHome) performLauncherAction(action)
                }
                if (refreshAgain) { refreshAgain = false; reload() }
            }
            runOnUiThread {
                if (swiping() || activeDrawerDrag != null) pendingInventory = applyInventory else applyInventory()
            }
        }
    }

    private fun findRemovedKeys(
        candidates: List<String>, list: List<App>, profiles: Map<Long, UserHandle>, successful: Set<UserHandle>,
        confirmed: Set<Pair<String, UserHandle>>
    ): Set<String> {
        val valid = list.mapTo(hashSetOf()) { it.key }
        val uninstall = mutableMapOf<Pair<UserHandle, String>, Boolean>()
        val removedApps = candidates.distinct().filterTo(hashSetOf()) { key ->
            if (key.startsWith("action:") || key.startsWith("web:") || key.startsWith("pin:") || key.startsWith("legacy:")) return@filterTo false
            val serial = key.substringBefore(':').toLongOrNull()?.takeIf { it >= 0 } ?: return@filterTo false
            val component = ComponentName.unflattenFromString(key.substringAfter(':')) ?: return@filterTo false
            val profile = profiles[serial] ?: return@filterTo false
            if ((component.packageName to profile) in confirmed) return@filterTo true
            if (key in valid || profile !in successful || users.isQuietModeEnabled(profile)) return@filterTo false
            uninstall.getOrPut(profile to component.packageName) { packageMissing(component.packageName, profile) }
        }
        val successfulSerials = successful.mapTo(hashSetOf()) { users.getSerialNumberForUser(it) }
        val quietSerials = profiles.filterValues { users.isQuietModeEnabled(it) }.keys
        val confirmedBySerial = confirmed.mapTo(hashSetOf()) { (pkg, user) -> users.getSerialNumberForUser(user) to pkg }
        val removedPins = findRemovedPinKeys(
            candidates, profiles.keys, successfulSerials, quietSerials, confirmedBySerial
        ) { serial, pkg ->
            val profile = profiles[serial] ?: return@findRemovedPinKeys false
            uninstall.getOrPut(profile to pkg) { packageMissing(pkg, profile) }
        }
        return removedApps + removedPins
    }

    private fun packageMissing(name: String, profile: UserHandle): Boolean {
        return try {
            val flags = PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
            appsApi.getApplicationInfo(name, flags, profile)
            false
        } catch (_: PackageManager.NameNotFoundException) {
            true
        } catch (failure: Exception) {
            Diagnostics.failure("Apps", failure)
            false
        }
    }

    private fun pruneRemovedApps(removed: Set<String>) {
        if (removed.isEmpty()) return
        val rows = itemRows()
        val groups = tabs()
        var shortcuts = 0
        var memberships = 0
        fun pruneMembers(item: JSONObject): JSONObject? {
            val old = members(item)
            val next = old.filterNot(removed::contains)
            if (old.size == next.size) return item
            memberships += old.size - next.size
            if (next.isEmpty() && (item.optBoolean("folder") || item.optString("kind") == "folder")) return null
            return JSONObject(item.toString()).put("members", JSONArray(next)).apply {
                optJSONObject("memberTargets")?.let { metadata -> removed.forEach { metadata.remove(it) } }
            }
        }
        val next = rows.filterNot {
            val remove = it.optString("kind") in listOf("app", "dock", "pin_shortcut") && it.optString("key") in removed
            if (remove) shortcuts++
            remove
        }.mapNotNull(::pruneMembers)
        val nextGroups = groups.mapNotNull(::pruneMembers)
        val homeChanged = next != rows
        val groupsChanged = nextGroups != groups
        if (!homeChanged && !groupsChanged) return
        if (homeChanged) saveItems(next, groups = nextGroups.takeIf { groupsChanged })
        else Store.write("tabs", nextGroups.jsonArray())
        if (groupsChanged) drawerRefresh?.invoke()
        folderId?.let { id ->
            val updated = (if (folderDrawer) nextGroups else next).firstOrNull { it.optString("id") == id }
            folderDialog?.let { dialog ->
                if (updated == null) dialog.dismiss() else displayFolder(dialog, updated, folderDrawer, folderKey)
            }
        }
        Diagnostics.event("Apps", "Pruned shortcuts=$shortcuts memberships=$memberships", removed.joinToString())
    }

    private fun invalidateIcon(key: String) {
        synchronized(icons) {
            iconVersions.merge(key, 1L, Long::plus)
            icons.remove(key)
        }
    }

    private fun warmIcons(list: List<App>) {
        if (prefetch.isShutdown || list.isEmpty()) return
        val session = warmSession.incrementAndGet()
        val generation = iconGeneration.get()
        val index = appIndex
        val visible = layoutCache.filter { location(it, page, false) }
        val dock = if (Store.bool("dock",true)) layoutCache.filter { location(it,dockPage,true) } else emptyList()
        val neighbor = (page + direction).takeIf { it in 0 until pages } ?: (page - direction)
        val nearby = layoutCache.filter { location(it,neighbor,false) }
        fun keys(items: List<JSONObject>) = items.map { it.optString("key") }
        fun previews(items: List<JSONObject>) = items.filter { it.optString("kind") == "folder" }.flatMap {
            val children = members(it)
            val side = previewSide(children.size, Store.int("iconSize",54))
            children.take(if (it.optBoolean("cover")) 1 else side * side)
        }
        val first = priorityIcons(keys(visible),keys(dock),previews(visible),keys(nearby) + previews(nearby))
            .mapNotNull { importedApp(it)?.key ?: index[it]?.key }.distinct()
        fun current() = session == warmSession.get() && generation == iconGeneration.get() && !prefetch.isShutdown
        prefetch.execute {
            val ordered = first.toHashSet()
            val rest = list.iterator()
            for (key in first) {
                if (!current()) return@execute
                if (icons.get(key) == null) index[key]?.let { requestIcon(it, true).join() }
            }
            fun batch() {
                repeat(8) {
                    if (!current() || !rest.hasNext()) return
                    val app = rest.next()
                    if (app.key !in ordered && icons.get(app.key) == null) requestIcon(app, true)
                }
                if (current()) prefetch.schedule({ batch() }, 24L, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            batch()
        }
    }

    private fun currentIcon(request: IconRequest) = request.generation == iconGeneration.get() &&
        request.version == (iconVersions[request.key] ?: 0L)

    // UI binds and background warming share the same in-flight work, including failures.
    private fun requestIcon(app: App, background: Boolean, request: IconRequest =
        IconRequest(app.key, iconGeneration.get(), iconVersions[app.key] ?: 0L)
    ): java.util.concurrent.CompletableFuture<LauncherIcon?> {
        val pending = java.util.concurrent.CompletableFuture<LauncherIcon?>()
        if (iconLoads.isShutdown) {
            pending.complete(null)
            return pending
        }
        loading.putIfAbsent(request,pending)?.let { return it }
        val task = Runnable {
            try {
                val icon = if (!currentIcon(request)) null else icons.get(app.key) ?: loadIcon(app)?.let { raw ->
                    prepareIcon(resources, raw, dp(64).coerceIn(64,192)) { drawable ->
                        if (app.info.user == Process.myUserHandle()) drawable
                        else packageManager.getUserBadgedIcon(drawable, app.info.user)
                    }
                }
                synchronized(icons) {
                    if (icon != null && currentIcon(request)) icons.put(app.key,icon)
                }
                pending.complete(icon.takeIf { currentIcon(request) })
            } catch (failure: Exception) {
                Diagnostics.failure("Icons",failure)
                pending.complete(null)
            } finally {
                loading.remove(request,pending)
            }
        }
        if (background) task.run() else iconLoads.execute(task)
        return pending
    }

    private fun currentPageView(): View? = (homePager?.getChildAt(0) as? RecyclerView)
        ?.findViewHolderForAdapterPosition(page)?.itemView

    // Count only attached views in the selected page and dock, including folder previews.
    private fun measureIcons(start: Long) {
        val mount = launcherMount ?: return
        if (!Diagnostics.enabled) return
        readyWatch?.let { if (mount.viewTreeObserver.isAlive) mount.viewTreeObserver.removeOnPreDrawListener(it) }
        readyPage = page
        readyStart = start
        val watch = object : ViewTreeObserver.OnPreDrawListener {
            var pageMs: Long? = null
            var dockMs: Long? = null
            override fun onPreDraw(): Boolean {
                if (!inventoryLoaded || applications || swiping() || page != readyPage) return true
                val visible = currentPageView() ?: return true
                val dock = dockContainer
                var failures = 0
                var pagePending = false
                var dockPending = false
                var count = 0
                for ((image,loaded) in readiness) {
                    if (!image.isAttachedToWindow) continue
                    var parent: View? = image
                    while (parent != null && parent !== visible && parent !== dock) parent = parent.parent as? View
                    if (parent == null) continue
                    if (!loaded) {
                        if (parent === visible) pagePending = true else dockPending = true
                        continue
                    }
                    count++
                    if (image.drawable == null || failedIcons.containsKey(image)) failures++
                }
                val elapsed = SystemClock.elapsedRealtime() - readyStart
                if (pagePending) pageMs = null else if (pageMs == null) pageMs = elapsed
                if (dockPending) dockMs = null else if (dockMs == null) dockMs = elapsed
                if (pagePending || dockPending) return true
                mount.viewTreeObserver.removeOnPreDrawListener(this)
                readyWatch = null
                Diagnostics.event("Icons","VisibleReady page=$page dock=$dockPage views=$count fallback=$failures pageMs=$pageMs dockMs=$dockMs ms=$elapsed")
                return true
            }
        }
        readyWatch = watch
        mount.viewTreeObserver.addOnPreDrawListener(watch)
        mount.invalidate()
    }

    private val failedIcons = java.util.WeakHashMap<ImageView,Boolean>()
    private fun finishIcon(view: ImageView, success: Boolean) {
        readiness[view] = true
        if (success) failedIcons.remove(view) else failedIcons[view] = true
        if (readyWatch != null) launcherMount?.invalidate()
    }

    private val siteLoads = Executors.newFixedThreadPool(2)
    private val siteRequests = mutableMapOf<String, MutableList<WeakReference<ImageView>>>()
    private val siteRetry = mutableMapOf<String, Long>()

    private fun loadSite(view: ImageView, key: String) {
        val url = importedTargets[key]?.optString("url").orEmpty()
        val manual = Store.text("icon_$key")
        val generation = iconGeneration.get()
        val cacheKey = "$generation:" + if (manual.isBlank() || manual == "original") "site:$url" else "manual:$manual"
        view.tag = cacheKey
        icons.get(cacheKey)?.let { view.setImageDrawable(it.drawable(resources)); finishIcon(view,true); return }
        view.setImageResource(R.drawable.ui_web)
        if (siteLoads.isShutdown || (siteRetry[cacheKey] ?: 0L) > SystemClock.elapsedRealtime()) return finishIcon(view,false)
        val pending = siteRequests.getOrPut(cacheKey) { mutableListOf() }
        pending += WeakReference(view)
        if (pending.size != 1) return
        siteLoads.execute {
            val bitmap = runCatching { SiteIcons.load(applicationContext, url, manual) }.getOrNull()
            runOnUiThread {
                val views = siteRequests.remove(cacheKey).orEmpty()
                if (isDestroyed || generation != iconGeneration.get()) return@runOnUiThread
                if (bitmap == null) {
                    views.forEach { ref -> ref.get()?.takeIf { it.tag == cacheKey }?.let { finishIcon(it,false) } }
                    siteRetry[cacheKey] = SystemClock.elapsedRealtime() + 60000L
                    return@runOnUiThread
                }
                val icon = android.graphics.drawable.BitmapDrawable(resources, bitmap)
                icon.constantState?.let { icons.put(cacheKey, LauncherIcon(it,false)) }
                views.forEach { ref -> ref.get()?.takeIf { it.tag == cacheKey }?.let { it.setImageBitmap(bitmap); finishIcon(it,true) } }
            }
        }
    }

    private fun loadShortcutIcon(view: ImageView, key: String, frame: IconFrame? = null) {
        val generation = iconGeneration.get()
        val version = iconVersions[key] ?: 0L
        val cacheKey = "$generation:$key:$version"
        view.tag = cacheKey
        icons.get(cacheKey)?.let {
            frame?.let { f -> shapeIcon(f, it.adaptive) }
            view.setImageDrawable(it.drawable(resources))
            finishIcon(view, true)
            return
        }
        view.setImageResource(R.drawable.ic_launcher)
        if (iconLoads.isShutdown) return
        val target = WeakReference(view)
        val meta = importedTargets[key]
        val iconFile = meta?.optString("iconFile").orEmpty()
        val manual = Store.text("icon_$key")
        iconLoads.execute {
            val icon = runCatching {
                var badgeUser: UserHandle? = null
                val raw: Drawable? = when {
                    manual.isNotEmpty() && manual != "original" ->
                        runCatching { contentResolver.openInputStream(Uri.parse(manual))?.use { Drawable.createFromStream(it, null) } }.getOrNull()
                    key.startsWith("pin:") -> {
                        val pin = parsePinKey(key)
                        val user = pin?.let { users.getUserForSerialNumber(it.userSerial) } ?: Process.myUserHandle()
                        if (user != Process.myUserHandle()) badgeUser = user
                        val live = if (pin != null && appsApi.hasShortcutHostPermission()) {
                            runCatching {
                                val query = LauncherApps.ShortcutQuery().setPackage(pin.packageName)
                                    .setShortcutIds(listOf(pin.shortcutId))
                                    .setQueryFlags(
                                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or
                                            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                                            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                                    )
                                appsApi.getShortcuts(query, user)?.firstOrNull()
                                    ?.let { appsApi.getShortcutIconDrawable(it, resources.displayMetrics.densityDpi) }
                            }.getOrNull()
                        } else null
                        live ?: ShortcutIcons.loadBitmap(applicationContext, iconFile)
                            ?.let { android.graphics.drawable.BitmapDrawable(resources, it) }
                            ?: pin?.let { runCatching { packageManager.getApplicationIcon(it.packageName) }.getOrNull() }
                    }
                    else -> {
                        ShortcutIcons.loadBitmap(applicationContext, iconFile)
                            ?.let { android.graphics.drawable.BitmapDrawable(resources, it) }
                            ?: meta?.optString("intentUri")?.takeIf { it.isNotBlank() }?.let { uri ->
                                runCatching {
                                    val parsed = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
                                    packageManager.resolveActivity(parsed, 0)?.loadIcon(packageManager)
                                }.getOrNull()
                            }
                    }
                }
                raw?.let { drawable ->
                    prepareIcon(resources, drawable, dp(64).coerceIn(64, 192)) { prepared ->
                        val profile = badgeUser
                        if (profile == null) prepared else packageManager.getUserBadgedIcon(prepared, profile)
                    }
                }
            }.onFailure { Diagnostics.failure("ShortcutIcons", it) }.getOrNull()
            synchronized(icons) {
                if (icon != null && generation == iconGeneration.get() && version == (iconVersions[key] ?: 0L)) {
                    icons.put(cacheKey, icon)
                }
            }
            runOnUiThread {
                val image = target.get() ?: return@runOnUiThread
                if (isDestroyed || image.tag != cacheKey || generation != iconGeneration.get()) return@runOnUiThread
                if (icon != null) {
                    frame?.let { shapeIcon(it, icon.adaptive) }
                    image.setImageDrawable(icon.drawable(resources))
                }
                finishIcon(image, icon != null)
            }
        }
    }

    private fun loadInto(view: ImageView, targetKey: String, frame: IconFrame? = null) {
        readiness[view] = false
        if (targetKey.startsWith("web:")) {
            frame?.let { shapeIcon(it,false) }
            return loadSite(view, targetKey)
        }
        if (targetKey.startsWith("pin:") || targetKey.startsWith("legacy:")) {
            return loadShortcutIcon(view, targetKey, frame)
        }
        val key = importedApp(targetKey)?.key ?: targetKey
        view.tag = key
        fun deliver(image: ImageView, icon: LauncherIcon?) {
            if (icon != null) {
                frame?.let { shapeIcon(it, icon.adaptive) }
                image.setImageDrawable(icon.drawable(resources))
            }
            finishIcon(image,icon != null)
        }
        icons.get(key)?.let { deliver(view,it); return }
        view.setImageResource(actionIcon(key))
        val app = appIndex[key] ?: return finishIcon(view,key.startsWith("action:"))
        if (iconLoads.isShutdown) return
        val request = IconRequest(key,iconGeneration.get(),iconVersions[key] ?: 0L)
        val target = WeakReference(view)
        requestIcon(app,false,request).thenAccept { icon ->
            runOnUiThread {
                val image = target.get()
                if (!isDestroyed && image != null && image.tag == key && currentIcon(request)) deliver(image,icon)
            }
        }
    }

    private fun itemRows() = Store.array("home").objects()
    private fun unpinRemovedShortcuts(
        beforeHome: List<JSONObject>, beforeTabs: List<JSONObject>,
        afterHome: List<JSONObject>, afterTabs: List<JSONObject>
    ) {
        val removed = findUnpinnedShortcutKeys(beforeHome, beforeTabs, afterHome, afterTabs)
        if (removed.isEmpty() || executor.isShutdown) return
        executor.execute {
            if (!appsApi.hasShortcutHostPermission()) return@execute
            removed.groupBy { it.userSerial to it.packageName }.forEach { (owner, items) ->
                val (serial, pkg) = owner
                val user = users.getUserForSerialNumber(serial) ?: return@forEach
                val droppedIds = items.mapTo(hashSetOf()) { it.shortcutId }
                runCatching {
                    val query = LauncherApps.ShortcutQuery().setPackage(pkg)
                        .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
                    val current = appsApi.getShortcuts(query, user).orEmpty().map { it.id }
                    val remaining = current.filterNot { it in droppedIds }
                    if (remaining.size != current.size) {
                        appsApi.pinShortcuts(pkg, remaining, user)
                        Diagnostics.event("PinShortcut", "Unpinned count=${current.size - remaining.size}", pkg)
                    }
                }.onFailure { Diagnostics.failure("PinShortcut", it) }
            }
        }
    }

    private fun saveItems(rows: List<JSONObject>, fillVacancies: Boolean = true,
                          groups: List<JSONObject>? = null, preservePage: Int? = null): PageChange {
        val previousHome = layoutCache.toList()
        val previousTabs = tabs()
        val oldIcons = collectReferencedIconFiles(previousHome, previousTabs)
        if (fillVacancies) {
            val before = if (preservePage == null) layoutCache else layoutCache.filterNot { location(it, preservePage, false) }
            fillVacatedCells(before, rows, homeRows(), homeColumns(), Store.bool("fillEmptyCells", true))
        }
        val stored = Store.int("pages", 1).coerceIn(1, 20)
        // A new destination becomes persistent only after successful placement.
        val count = committedPageCount(stored, rows.any { location(it, stored, false) })
        val added = count > stored
        val change = removeEmptyPages(layoutCache, rows, count, defaultPage(),
            if (added) stored else page.coerceIn(0, count - 1), Store.bool("removeEmptyPages", true))
        val effectiveTabs = groups ?: previousTabs
        Store.writeLayout(rows.jsonArray(), groups?.jsonArray(), change.count, change.default)
        unpinRemovedShortcuts(previousHome, previousTabs, rows, effectiveTabs)
        if (oldIcons.isNotEmpty() && !executor.isShutdown) {
            executor.execute { ShortcutIcons.deleteUnused(applicationContext, oldIcons, rows, effectiveTabs) }
        }
        if (added || change.deleted.isNotEmpty()) {
            temporaryPage = false
            pages = change.count
            page = change.current
            homeOrigin = null
            readerFocus.cancel()
        }
        applyLayout(rows, resized = added || change.deleted.isNotEmpty())
        if (added || change.deleted.isNotEmpty()) {
            syncPager()
            if (change.deleted.isNotEmpty()) handler.post {
                announceNavigation(tr("Empty page removed", "Пустая страница удалена", "Саҳифаи холӣ нест шуд"))
            }
        }
        return change
    }

    private fun syncPager() {
        homePages?.updatePresentation()
        homePager?.setCurrentItem(page, false)
        updatePageChrome(page)
    }

    private fun applyLayout(rows: List<JSONObject>, resized: Boolean = false) {
        val previous = layoutCache
        homeRevision = Store.homeRevision
        layoutCache = rows
        positionIndicator()
        diagnoseLayout()
        fun pagesOf(values: List<JSONObject>) = values.filterNot(::isDockItem)
            .groupBy { it.optInt("page") }.mapValues { (_,items) -> items.map(JSONObject::toString) }
        val old = pagesOf(previous)
        val current = pagesOf(rows)
        if (!resized) {
            (old.keys + current.keys).filter { old[it] != current[it] && it in 0 until pages }
                .forEach { homePages?.notifyItemChanged(it) }
        }
        if (previous.filter(::isDockItem).map(JSONObject::toString) !=
            rows.filter(::isDockItem).map(JSONObject::toString)) rebuildDock()
    }

    private fun seedDock(list: List<App>) {
        if (list.isEmpty() || Store.runtime.contains("launcherInstalled")) return
        val existing = itemRows()
        if (existing.isNotEmpty()) return
        fun find(intent: Intent): String? {
            val candidates = packageManager.queryIntentActivities(intent, 0)
            val preferred = packageManager.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            val packages = listOfNotNull(preferred?.activityInfo?.packageName) +
                candidates.map { it.activityInfo.packageName }
            return packages.firstNotNullOfOrNull { name ->
                list.firstOrNull { it.info.user == Process.myUserHandle() && it.info.componentName.packageName == name }?.key
            }
        }
        val keys = listOfNotNull(find(Intent(Intent.ACTION_DIAL)),
            find(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)),
            find(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))) ?:
                find(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
            "action:settings").distinct()
        if (keys.size > Store.int("homeColumns", 4) && !Store.settings().has("dockColumns")) Store.change("dockColumns" to keys.size)
        saveItems(keys.map { key ->
            JSONObject().put("id", UUID.randomUUID().toString()).put("kind", "dock").put("page", 0).put("key", key)
        })
    }

    private fun addNewApps(list: List<App>) {
        val current = list.groupBy { it.key.substringBefore(':') + ":" + it.info.applicationInfo.packageName }
        val runtime = Store.runtime
        val previous = runtime.getStringSet("launcherInstalled", null)
        if (previous == null && list.isEmpty()) return
        // An unavailable profile has no visible apps and must retain its existing inventory.
        val loaded = current.keys.mapTo(hashSetOf()) { it.substringBefore(':') }
        val retained = previous.orEmpty().filter { it.substringBefore(':') !in loaded }
        runtime.edit().putStringSet("launcherInstalled", current.keys.toSet() + retained).apply()
        if (previous == null || !Store.bool("autoAddApps") || locked()) return
        val existing = itemRows().toMutableList()
        val present = existing.map { it.optString("key") }.toSet()
        var limit = pages
        val free = mutableMapOf<Int, Int>()
        fun vacancies(at: Int): Int {
            val grid = CellMap(existing.filter { location(it, at, false) }, homeRows(), homeColumns())
            return (0 until homeRows() * homeColumns()).count { i ->
                grid.at(PocoLayout.Cell(i / homeColumns(), i % homeColumns())) == null
            }
        }
        var inserted = false
        for (key in current.keys - previous) {
            val app = current.getValue(key).first()
            if (app.info.componentName.packageName == packageName || app.key in present || app.info.applicationInfo.packageName in iconPacks && Store.bool("hideIconPacks")) continue
            val index = (0 until limit).firstOrNull { at -> free.getOrPut(at) { vacancies(at) } > 0 }
                 ?: if (limit < 20) limit++ else break
            free[index] = free.getOrPut(index) { vacancies(index) } - 1
            existing += JSONObject().put("id", UUID.randomUUID().toString()).put("kind","app").put("page",index).put("key",app.key)
            inserted = true
        }
        if (!inserted) return
        if (limit == pages) saveItems(existing)
        else {
            pages = limit
            Store.writeLayout(existing.jsonArray(), null, pages, defaultPage())
            render()
        }
    }
    private fun tabs() = Store.array("tabs").objects()
    private fun importedApp(key: String): App? {
        val target = importedTargets[key]?.takeIf { key.startsWith("import:") } ?: return null
        appIndex[target.optString("appKey")]?.let { return it }
        val pkg = target.optString("appPackage")
        val title = target.optString("title")
        val candidates = if (pkg.isEmpty()) apps.filter { it.name.equals(title, true) }
            else apps.filter { it.info.componentName.packageName == pkg }
        return PocoLayout.matchApp(candidates.map {
            PocoLayout.App(it.key, it.name, it.info.componentName.packageName)
        }, title, pkg)?.let { appIndex[it.key] }
    }

    private fun appName(key: String): String {
        if (key.startsWith("web:") || key.startsWith("pin:") || key.startsWith("legacy:")) {
            Store.text("label_$key").takeIf(String::isNotBlank)?.let { return it }
            importedTargets[key]?.optString("label")?.takeIf(String::isNotBlank)?.let { return it }
        }
        importedTargets[key]?.optString("title")?.takeIf(String::isNotBlank)?.let { return it }
        if (key.startsWith("action:")) return actionLabels()[key.substringAfter(':')].orEmpty()
        val app = appIndex[key]
        return Store.text("label_$key").ifBlank { app?.name ?: key.substringAfter(':').substringBefore('/') }
    }

    private var fontStamp = -1L
    private var userFont: Typeface? = null
    private fun font(): Typeface? {
        if (!Store.bool("customFont")) return null
        val file = File(filesDir,"launcher.ttf")
        val stamp = file.lastModified()
        if (stamp != fontStamp) {
            userFont = if (stamp > 0) runCatching { Typeface.createFromFile(file) }.getOrNull() else null
            fontStamp = stamp
        }
        return userFont
    }

    private fun openNotification(key: String, preview: NotificationPreview) {
        val contentIntent = preview.contentIntent ?: return targetApp(key)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                contentIntent.send(options.toBundle())
            } else {
                contentIntent.send()
            }
        } catch (_: PendingIntent.CanceledException) {
            return targetApp(key)
        }
        preview.dismissKey?.let { LauncherNotifications.dismiss(it) }
    }

    private fun targetApp(key: String, sourceBounds: android.graphics.Rect? = null) {
        if (key.startsWith("action:")) { performLauncherAction(key.substringAfter(':')); return }
        val imported = importedTargets[key]
        if (key.startsWith("web:") && imported != null) { openWebShortcut(imported); return }
        if (key.startsWith("pin:")) { openPinnedShortcut(key, imported, sourceBounds); return }
        if (key.startsWith("legacy:") && imported != null) { openLegacyShortcut(key, imported); return }
        val selected = importedApp(key) ?: appIndex[key]
        if (selected == null) {
            message(tr("App is unavailable", "Приложение недоступно", "Барнома дастнорас аст"))
            return
        }
        val launchKey = selected.key
        val origin = if (applications) drawerOrigin else homeOrigin
        val start = {
            try {
                val options = if (Store.bool("launchAnimation") && Store.int("animation", 180) > 0)
                    ActivityOptions.makeCustomAnimation(this, R.anim.launch_enter, R.anim.launch_exit).toBundle() else null
                if (selected.info.componentName.packageName == packageName) settings()
                else appsApi.startMainActivity(selected.info.componentName, selected.info.user, null, options)
                appOrigin = origin
                lastApp = launchKey
                val uses = Store.runtime.getInt("uses_$launchKey", 0)
                Store.runtime.edit().putInt("uses_$launchKey", uses + 1).apply()
                if (Store.bool("frequent")) handler.post { if (!isDestroyed) refreshFrequent?.invoke() }
            } catch (_: Exception) { message(tr("Could not launch the app", "Не удалось открыть приложение", "Кушодани барнома муяссар нашуд")) }
            Unit
        }
        if (Store.bool("lock_$launchKey") && (unlockUntil[launchKey] ?: -1L) < SystemClock.elapsedRealtime()) authenticate(launchKey, start) else start()
    }

    private fun openWebShortcut(target: JSONObject) {
        val url = PocoLayout.webUrl(target.optString("url"))
        if (url == null) {
            message(tr("Link unavailable", "Адрес ссылки недоступен", "Суроғаи пайванд дастнорас аст"))
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        val browser = target.optString("browserPackage")
        fun launched() {
            appOrigin = if (applications) drawerOrigin else homeOrigin
            lastApp = target.optString("key")
        }
        if (browser.isNotBlank()) {
            try {
                startActivity(Intent(intent).setPackage(browser))
                launched()
                return
            } catch (_: android.content.ActivityNotFoundException) {
                // The selected browser cannot handle this link on this device.
            } catch (_: SecurityException) {
                // Use Android's normal browser dispatch if the activity is inaccessible.
            }
        }
        if (openSystem(intent)) launched()
    }

    private fun openPinnedShortcut(key: String, target: JSONObject?, sourceBounds: android.graphics.Rect?) {
        val parsed = parsePinKey(key)
        val pkg = target?.optString("packageName").orEmpty().ifBlank { parsed?.packageName.orEmpty() }
        val shortcutId = target?.optString("shortcutId").orEmpty().ifBlank { parsed?.shortcutId.orEmpty() }
        val serial = if (target?.has("userSerial") == true) target.optLong("userSerial", -1L) else (parsed?.userSerial ?: -1L)
        if (pkg.isBlank() || shortcutId.isBlank() || serial < 0L) {
            message(tr("Shortcut is unavailable", "Ярлык недоступен", "Миёнабур дастнорас аст"))
            return
        }
        val user = users.getUserForSerialNumber(serial) ?: Process.myUserHandle()
        if (users.isQuietModeEnabled(user) || packageMissing(pkg, user)) {
            message(tr("Shortcut or app is unavailable", "Ярлык или приложение недоступны", "Миёнабур ё барнома дастнорас аст"))
            return
        }
        val options = if (Store.bool("launchAnimation") && Store.int("animation", 180) > 0)
            ActivityOptions.makeCustomAnimation(this, R.anim.launch_enter, R.anim.launch_exit).toBundle() else null
        try {
            appsApi.startShortcut(pkg, shortcutId, sourceBounds, options, user)
            appOrigin = if (applications) drawerOrigin else homeOrigin
            lastApp = key
        } catch (failure: Exception) {
            Diagnostics.failure("PinShortcut", failure)
            message(tr("Could not open shortcut. The app or shortcut may have been removed.",
                "Не удалось открыть ярлык. Возможно, приложение или ярлык были удалены.",
                "Миёнабур кушода нашуд. Шояд барнома ё миёнабур ҳазф шудаанд."))
        }
    }

    private fun openLegacyShortcut(key: String, target: JSONObject) {
        val uri = target.optString("intentUri")
        val parsed = runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) }
            .onFailure { Diagnostics.failure("LegacyShortcut", it) }
            .getOrNull()
        if (parsed == null) {
            message(tr("Shortcut is unavailable", "Ярлык недоступен", "Миёнабур дастнорас аст"))
            return
        }
        parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun launched() {
            appOrigin = if (applications) drawerOrigin else homeOrigin
            lastApp = key
        }
        try {
            startActivity(parsed)
            launched()
        } catch (security: SecurityException) {
            Diagnostics.failure("LegacyShortcut", security)
            val fallback = legacyCallFallback(parsed)
            if (fallback != null && openSystem(fallback)) {
                launched()
            } else if (fallback == null) {
                message(tr("Permission required to open this shortcut",
                    "Для открытия этого ярлыка требуется разрешение",
                    "Барои кушодани ин миёнабур иҷозат лозим аст"))
            }
        } catch (failure: Exception) {
            Diagnostics.failure("LegacyShortcut", failure)
            val fallback = legacyCallFallback(parsed)
            if (fallback != null && openSystem(fallback)) launched()
            else message(tr("Could not open shortcut", "Не удалось открыть ярлык", "Миёнабур кушода нашуд"))
        }
    }

    private fun authenticate(key: String, action: () -> Unit) {
        val device = getSystemService(KeyguardManager::class.java)
        if (!device.isDeviceSecure) {
            message(tr("Set an Android screen lock first", "Сначала установите блокировку экрана Android", "Аввал қулфи экрани Android-ро танзим кунед"))
            return
        }
        val finish = {
            unlockUntil[key] = SystemClock.elapsedRealtime() + Store.int("lockTimeout", 0).coerceIn(0, 30) * 60000L
            action()
        }
        val allowed = if (Build.VERSION.SDK_INT >= 30) BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL else BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val prompt = BiometricPrompt(this, mainExecutorCompat(), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finish()
        })
        runCatching {
            prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(appName(key)).setAllowedAuthenticators(allowed).build())
        }.onFailure { message(tr("Android authentication is unavailable", "Проверка подлинности Android недоступна", "Санҷиши ҳувият дастнорас аст")) }
    }
    private fun mainExecutorCompat() = java.util.concurrent.Executor { runnable -> handler.post(runnable) }

    private fun View.whenAttached(action: (View) -> Unit) {
        if (isAttachedToWindow) {
            action(this)
            return
        }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                view.removeOnAttachStateChangeListener(this)
                action(view)
            }

            override fun onViewDetachedFromWindow(view: View) = Unit
        })
    }

    override fun navigationBackdropColor(): Int =
        if (!applications && Store.bool("wallpaper", true)) Color.TRANSPARENT else palette.background

    override val darkThemeRes get() = R.style.DarkHomeTheme
    private var wallpaperArgb: Int? = null
    private var stopWallpaperObserver: (() -> Unit)? = null
    override fun wallpaperAccent() = wallpaperArgb

    private fun observeWallpaper() {
        if (Build.VERSION.SDK_INT < 27) return
        val manager = WallpaperManager.getInstance(this)
        var changed = false
        fun update(color: Int?) {
            if (isDestroyed || isFinishing || wallpaperArgb == color) return
            val oldAccent = palette.accent
            wallpaperArgb = color
            if (oldAccent != palette.accent && drawerLayer != null) {
                discardDrawer()
                if (applications) drawer()
            }
            applyWindow()
        }
        val listener = WallpaperManager.OnColorsChangedListener { colors, which ->
            if (which and WallpaperManager.FLAG_SYSTEM != 0) {
                changed = true
                update(colors?.primaryColor?.toArgb())
            }
        }
        runCatching { manager.addOnColorsChangedListener(listener, handler) }.onSuccess {
            stopWallpaperObserver = { runCatching { manager.removeOnColorsChangedListener(listener) } }
        }
        executor.execute {
            val initial = runCatching { manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb() }.getOrNull()
            handler.post { if (!changed) update(initial) }
        }
    }

    private data class Bars(val color: Int, val lightNav: Boolean, val lightStatus: Boolean)
    private var lastBars: Bars? = null
    private var lastMode: String? = null
    private var lastOrientation: Int? = null
    private var lastWallpaper: Boolean? = null
    private var lastBlur = 0

    @Suppress("DEPRECATION")
    private fun applyWindow() {
        val mount = launcherMount ?: return
        val orientation = if (Store.bool("rotate")) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (lastOrientation != orientation) {
            lastOrientation = orientation
            requestedOrientation = orientation
        }
        val wallpaper = Store.bool("wallpaper", true)
        if (lastWallpaper != wallpaper) {
            lastWallpaper = wallpaper
            if (wallpaper) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        }
        if (!mount.isAttachedToWindow) {
            mount.whenAttached { if (!isFinishing && !isDestroyed) applyWindow() }
            return
        }
        val mode = Store.text("immersion")
        val decor = window.decorView
        if (lastMode != mode) {
            lastMode = mode
            val statusHidden = mode == "status" || mode == "both"
            val navHidden = mode == "navigation" || mode == "both"
            if (Build.VERSION.SDK_INT >= 30) {
                decor.windowInsetsController?.apply {
                    val status = WindowInsets.Type.statusBars()
                    val navigation = WindowInsets.Type.navigationBars()
                    if (statusHidden) hide(status) else show(status)
                    if (navHidden) hide(navigation) else show(navigation)
                    systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                decor.systemUiVisibility = (if (statusHidden) View.SYSTEM_UI_FLAG_FULLSCREEN else 0) or
                    (if (navHidden) View.SYSTEM_UI_FLAG_HIDE_NAVIGATION else 0) or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                lastBars = null
            }
        }
        val lightNav = !dark && (applications || !wallpaper ||
            wallpaperArgb?.let { Color.luminance(it) >= .35f } != false)
        val bars = Bars(navigationBackdropColor(), lightNav, Store.bool("darkBars", !dark))
        if (lastBars != bars) {
            lastBars = bars
            applyNavigationAppearance(color = bars.color, lightIconsBackground = bars.lightNav,
                lightStatusBackground = bars.lightStatus)
            refreshNavigationBackdrop()
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val blur = if (applications && Store.bool("drawerBlur")) dp(32) else 0
            if (blur != lastBlur) {
                window.setBackgroundBlurRadius(blur)
                lastBlur = blur
            }
        }
    }

    private fun measureFrame(view: View, event: String, start: Long) {
        val observer = view.viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (observer.isAlive) observer.removeOnPreDrawListener(this)
                else view.viewTreeObserver.removeOnPreDrawListener(this)
                if (Diagnostics.enabled && view.isShown) {
                    val timing = "$event preDrawMs=${SystemClock.elapsedRealtime() - start}"
                    Diagnostics.event("Home", timing)
                    android.util.Log.i("TJHomePerf", timing)
                }
                return true
            }
        })
        view.invalidate()
    }

    private fun render() {
        if (swiping()) { renderDue = true; return }
        val start = SystemClock.elapsedRealtime()
        try { renderContent() } finally {
            Diagnostics.event("Home", "Render drawer=$applications page=$page ms=${SystemClock.elapsedRealtime() - start}")
        }
    }

    private fun diagnoseLayout() {
        if (!Diagnostics.enabled) return
        val widgets = layoutCache.filter { it.optString("kind") == "widget" }
        val kinds = layoutCache.groupingBy { it.optString("kind") }.eachCount()
        Diagnostics.updateLayout("pages=$pages dockPages=${Store.int("dockPages", 1)} kinds=$kinds apps=${apps.size} " +
            "iconCache=${icons.size()}/${icons.maxSize()} hits=${icons.hitCount()} misses=${icons.missCount()}",
            widgets.joinToString { "${it.optInt("width")}x${it.optInt("height")} ${it.optString("provider")}" })
    }

    private fun renderContent() {
        if (isFinishing || isDestroyed) return
        endSelection()
        drawerDropZones.clear()
        handler.post { flushIdle() }
        val settingsChanged = settingsRevision != Store.settingsRevision
        if (drawerLayer != null && drawerStyle != currentDrawerStyle()) discardDrawer()
        settingsRevision = Store.settingsRevision
        renderedSettings = Store.settings()
        homeRevision = Store.homeRevision
        layoutCache = itemRows()
        diagnoseLayout()
        homePages = null
        homePager = null
        dockContainer = null
        pageIndicator = null
        pagerAnimation?.cancel()
        val content = object : LinearLayout(this) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean =
                !applications && super.dispatchTouchEvent(event)
        }.apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            if (!Store.bool("wallpaper", true)) setBackgroundColor(palette.background)
            else if (Store.bool("wallpaperShade")) background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x880d251a.toInt(), 0x220d251a, 0x880d251a.toInt()))
        }
        homeLayer?.let { launcherMount?.removeView(it) }
        homeLayer = content
        mountLauncherContent(content)
        page = page.coerceIn(0,pages-1)
        val pager = ViewPager2(this).apply {
            id = View.generateViewId()
            isUserInputEnabled = true
            (getChildAt(0) as? RecyclerView)?.overScrollMode = View.OVER_SCROLL_NEVER
            val source = HomePages()
            adapter = source
            offscreenPageLimit = if (pages <= 4) 2 else 1
            (getChildAt(0) as? RecyclerView)?.apply {
                itemAnimator = null
                setItemViewCacheSize(3)
            }
            homePages = source
            val effect = Store.text("effect","slide")
            if (effect in setOf("fade","scale")) setPageTransformer { view, position ->
                val distance = abs(position).coerceIn(0f,1f)
                view.alpha = if (effect == "fade") 1f - .67f*distance else 1f - .27f*distance
                val size = if (effect == "scale") 1f - .15f*distance else 1f
                view.scaleX = size
                view.scaleY = size
            }
            setCurrentItem(page,false)
        }
        homePager = pager
        content.addView(pager,LinearLayout.LayoutParams(-1,0,1f))
        if (choosing != null) content.addView(row().apply {
            addView(iconButton(R.drawable.ui_previous, tr("Previous page","Предыдущая страница","Саҳифаи пеш"), homeControlColor()) {
                turnPage(-1)
            }, LinearLayout.LayoutParams(dp(52),dp(52)))
            addView(compactButton(getString(android.R.string.cancel)) { finishChoosing() }, LinearLayout.LayoutParams(0,-2,1f))
            addView(iconButton(R.drawable.ui_next, tr("Next page","Следующая страница","Саҳифаи навбатӣ"), homeControlColor()) {
                turnPage(1)
            }, LinearLayout.LayoutParams(dp(52),dp(52)))
        }) else buildHomeControls(content)
        updatePageChrome(page)
        registerPager(pager)
        if (settingsChanged) drawerRefresh?.invoke()
        if (applications) drawer() else applyWindow()
    }

    private fun buildHomeControls(content: LinearLayout) {
        val actions = listOf(
            tr("Previous page","Предыдущая страница","Саҳифаи пеш") to { turnPage(-1) },
            tr("Next page","Следующая страница","Саҳифаи навбатӣ") to { turnPage(1) },
            tr("Home actions","Действия рабочего стола","Амалҳои мизи корӣ") to ::homeMenu
        )
        val strip = row().apply { gravity = Gravity.CENTER }
        val indicator = PageIndicator().apply {
            isFocusable = true
            isClickable = true
            setOnClickListener { homeMenu() }
            customActions(this, actions)
        }
        pageIndicator = indicator
        strip.addView(indicator, LinearLayout.LayoutParams(dp(130), dp(48)))
        content.addView(strip, LinearLayout.LayoutParams(-1, dp(48)))
        dockContainer = column().also { content.addView(it) }
        rebuildDock()
    }

    private fun registerPager(pager: ViewPager2) {
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                if (homePager === pager && state == ViewPager2.SCROLL_STATE_IDLE) pager.post { flushIdle() }
            }
            override fun onPageSelected(position: Int) {
                if (homePager !== pager || position !in 0 until pages) return
                val next = position
                val changed = page != next
                if (changed) direction = if (next > page) 1 else -1
                page = next
                if (changed) {
                    measureIcons(SystemClock.elapsedRealtime())
                    warmIcons(apps)
                }
                updatePageChrome(page)
                if (changed) { homeOrigin = null; readerFocus.cancel() }
                if (changed && activeDrawerDrag != null) {
                    spokenTarget = null
                    speakDrag(if (temporaryPage && page == pages - 1)
                        tr("New page, page ${page + 1} of $pages", "Новая страница, страница ${page + 1} из $pages",
                            "Саҳифаи нав, саҳифаи ${page + 1} аз $pages") else pageLabel(page))
                } else if (changed && !applications) announceNavigation(if (choosing != null) pageLabel(page) else homeAnnouncement())
            }
        })
    }

    private fun homeControlColor() = if (Store.bool("wallpaper", true)) Color.WHITE else palette.title

    private inner class PageIndicator : View(this@HomeActivity) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private var current = 1
        private var total = 1

        fun update(number: Int, pages: Int, label: String) {
            current = number
            total = pages
            contentDescription = label
            invalidate()
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            val gap = minOf(dp(11).toFloat(), (width - dp(14)).toFloat() / total)
            val start = (width - gap * (total - 1)) / 2f
            paint.color = homeControlColor()
            repeat(total) { index ->
                paint.alpha = if (index + 1 == current) 255 else 108
                canvas.drawCircle(start + index * gap, height / 2f, minOf(gap * 0.33f, dp(3).toFloat()), paint)
            }
        }
    }

    private inner class HomeScroll : ScrollView(this@HomeActivity) {
        var viewportHeight = 0
            private set

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            viewportHeight = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private inner class HomePage(val scroll: HomeScroll) : RecyclerView.ViewHolder(scroll) {
        var boundPage = Int.MIN_VALUE
        var boundItems = emptyList<JSONObject>()
        var boundPresentation = -1L
    }
    private inner class HomePages : RecyclerView.Adapter<HomePage>() {
        private var presentation = 0L
        init { setHasStableIds(true) }
        override fun getItemId(position: Int) = position.toLong()
        fun updatePresentation() {
            presentation++
            notifyDataSetChanged()
        }
        override fun getItemCount() = pages

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = HomePage(HomeScroll().apply {
            layoutParams = RecyclerView.LayoutParams(-1,-1)
            isFillViewport = true
            clipToPadding = false
        })

        override fun onBindViewHolder(holder: HomePage, position: Int) {
            val logicalPage = position
            val scroll = holder.scroll
            val items = layoutCache.filter { location(it, logicalPage, false) }
            if (holder.boundPage == logicalPage && holder.boundPresentation == presentation &&
                holder.boundItems == items) return
            if (holder.boundPage != logicalPage) scroll.scrollTo(0,0)
            holder.boundPage = logicalPage
            holder.boundItems = items
            holder.boundPresentation = presentation
            scroll.removeAllViews()
            val body = column().apply {
                val margin = Store.int("margin",12).coerceIn(0,32)
                setPadding(dp(margin),dp(7),dp(margin),0)
            }
                if (choosing == null && (Store.bool("homeSearch") || Store.bool("screenSearchBar"))) {
                    val search = compactButton(searchName()) { openDrawer(true) }.apply { setTextColor(homeControlColor()) }
                    body.addView(searchCapsule(search, homeControlColor()))
                }
                homeGrid(body, scroll, logicalPage, items)
            scroll.addView(body)
        }
    }

    private fun updatePageChrome(at: Int) {
        val number = at+1
        val total = pages
        val label = tr("Page $number of $total","Страница $number из $total","Саҳифаи $number аз $total")
        pageIndicator?.update(number, total, label)
        if (Store.bool("wallpaperScroll")) root?.whenAttached { content ->
            if (root !== content || page != at) return@whenAttached
            val token = content.windowToken ?: return@whenAttached
            runCatching {
                WallpaperManager.getInstance(this).setWallpaperOffsets(token,
                    if (pages == 1) .5f else at.coerceAtLeast(0).toFloat() / (pages-1),.5f)
            }
        }
    }

    private fun dockPages() = Store.int("dockPages", 1).coerceIn(1, 5)

    private fun dockAnnouncement(): String {
        val dockPages = dockPages()
        return tr("Dock, page ${dockPage + 1} of $dockPages", "Док-бар, страница ${dockPage + 1} из $dockPages",
            "Лавҳа, саҳифаи ${dockPage + 1} аз $dockPages")
    }

    private var dockNext: View? = null
    private fun switchDock(step: Int, fromButton: Boolean = false, dragging: Boolean = false) {
        dockPage = Math.floorMod(dockPage + step, dockPages())
        measureIcons(SystemClock.elapsedRealtime())
        rebuildDock()
        warmIcons(apps)
        if (dragging) {
            spokenTarget = null
            speakDrag(dockAnnouncement())
        } else {
            if (fromButton && screenReaderActive()) dockContainer?.let { holder ->
                readerFocus.afterLayout(holder) { dockNext }
            }
            announceNavigation(dockAnnouncement())
        }
    }

    private fun rebuildDock() {
        dockNext = null
        val holder = dockContainer ?: return
        val activeDockWidgetIds = if (Store.bool("dock", true)) {
            layoutCache.filter { isDockItem(it) && it.optInt("page") == dockPage && it.optString("kind") == "widget" }
                .mapNotNull { it.optInt("widgetId", -1).takeIf { id -> id >= 0 } }.toSet()
        } else emptySet()
        fun release(view: View) {
            deferredWidgets.remove(view)
            drawerDropZones.remove(view)
            if (view is AppWidgetHostView) {
                deferredSizes.remove(view)
                if (view.appWidgetId !in activeDockWidgetIds) {
                    widgetViews.remove(view.appWidgetId)
                }
            }
            if (view is ViewGroup) {
                for (i in view.childCount - 1 downTo 0) release(view.getChildAt(i))
            }
        }
        release(holder)
        holder.removeAllViews()
        if (Store.bool("dock", true)) renderDock(holder)
        positionIndicator()
    }

    private fun positionIndicator() {
        val content = homeLayer ?: return
        val strip = pageIndicator?.parent as? LinearLayout ?: return
        // Keep the last row next to system navigation without moving the grid during a swipe.
        val clockAtBottom = !Store.bool("dock", true) && layoutCache.any {
            it.optBoolean("builtInClock") && it.optInt("row", -1) + it.optInt("height", 1) >= homeRows()
        }
        val index = if (clockAtBottom) 0 else 1
        if (content.indexOfChild(strip) != index) {
            content.removeView(strip)
            content.addView(strip, index)
        }
    }

    private fun labelTypeface() = Typeface.create(font() ?: Typeface.DEFAULT, Store.int("fontStyle",0).coerceIn(0,3))

    private fun tileHeight(): Int {
        val label = TextView(this).apply {
            textSize = Store.int("labelSize",13).coerceIn(10,22).toFloat()
            typeface = labelTypeface()
        }
        val metrics = label.paint.fontMetricsInt
        val lines = Store.int("labelLines",1).coerceIn(1,2)
        return dp(Store.int("iconSize",54).coerceIn(24,68) + 10) +
            metrics.bottom - metrics.top + (lines - 1) * label.lineHeight
    }

    private val selectionPaint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = dp(16).toFloat()
            typeface = Typeface.DEFAULT_BOLD
        }
    }

    private inner class TileColumn : LinearLayout(this@HomeActivity) {
        var selectionSource: DrawerDrag? = null

        fun syncSelection() {
            val source = selectionSource ?: return
            isSelected = selection?.items?.contains(source) == true
            alpha = if (isSelected && contentDrag) 0f else 1f
            invalidate()
        }

        override fun dispatchDraw(canvas: android.graphics.Canvas) {
            super.dispatchDraw(canvas)
            if (!isSelected || selectionSource == null || childCount == 0) return
            val icon = getChildAt(0)
            val x = icon.left + dp(11).toFloat()
            val y = icon.bottom - dp(11).toFloat()
            val paint = selectionPaint
            paint.color = Color.WHITE
            canvas.drawCircle(x, y, dp(13).toFloat(), paint)
            paint.color = 0xff0646ab.toInt()
            canvas.drawCircle(x, y, dp(11).toFloat(), paint)
            paint.color = Color.WHITE
            canvas.drawText("✓", x, y - (paint.ascent() + paint.descent()) / 2, paint)
        }

        var identity = ""
        var refreshLabel: (() -> Unit)? = null
        var refreshShape: (() -> Unit)? = null
        var refreshFolder: (() -> Unit)? = null
        override fun sendAccessibilityEventUnchecked(event: android.view.accessibility.AccessibilityEvent) {
            if (event.eventType == android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) remember(this)
            super.sendAccessibilityEventUnchecked(event)
        }
        override fun performClick(): Boolean {
            remember(this)
            return super.performClick()
        }
        init { orientation = VERTICAL }
        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (childCount > 0 && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                val space = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(1)
                var side = minOf(dp(Store.int("iconSize",54).coerceIn(24,68)), space)
                if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
                    val room = MeasureSpec.getSize(heightMeasureSpec)
                    val pad = ((room - side) / 12).coerceIn(0, dp(3))
                    setPadding(paddingLeft, pad, paddingRight, pad)
                    val label = (getChildAt(1) as? TextView)?.takeIf { it.visibility != View.GONE }
                    if (label != null) {
                        val exact = MeasureSpec.makeMeasureSpec(space, MeasureSpec.EXACTLY)
                        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                        label.maxLines = Store.int("labelLines",1).coerceIn(1,2)
                        label.textSize = Store.int("labelSize",13).coerceIn(10,22).toFloat()
                        label.measure(exact, free)
                        if (label.measuredHeight > room / 2) {
                            label.maxLines = 1
                            label.measure(exact, free)
                            if (label.measuredHeight > room / 2) {
                                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                                    (label.textSize * room * .45f / label.measuredHeight).coerceAtLeast(1f))
                                label.measure(exact, free)
                            }
                        }
                    }
                    side = minOf(side, (room - 2 * pad - (label?.measuredHeight ?: 0)).coerceAtLeast(1))
                }
                getChildAt(0).layoutParams.apply { width = side; height = side }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private inner class PositionedHomeGrid(
        private val columns: Int,
        private val rows: Int,
        private val availableHeight: () -> Int
    ) : FrameLayout(this@HomeActivity) {
        private val cells = mutableListOf<PocoLayout.Cell>()
        private lateinit var geometry: HomeGridGeometry


        fun addCell(view: View, cell: PocoLayout.Cell) {
            cells += cell
            addView(view)
        }

        fun cellAtScreen(x: Int, y: Int): PocoLayout.Cell? {
            if (!::geometry.isInitialized) return null
            val pos = IntArray(2).also(::getLocationOnScreen)
            return geometry.cellAt(x - pos[0], y - pos[1])
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val gap = dp(2)
            geometry = HomeGridGeometry(width, availableHeight(), columns, rows, gap, gap)
            cells.forEachIndexed { index, cell ->
                val bounds = geometry.bounds(cell)
                val child = getChildAt(index)
                val w = bounds.right - bounds.left
                val h = bounds.bottom - bounds.top
                var natural = h
                if (child is WidgetFrame) natural = maxOf(h, child.minimumHeight)
                if (child is LinearLayout && child !is TileColumn) {
                    child.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                    natural = maxOf(h, child.measuredHeight)
                }
                // Keep the provider's minimum layout size and fit the whole view into its span.
                val scale = if (h in 1 until natural) h.toFloat() / natural else 1f
                child.scaleX = scale
                child.scaleY = scale
                child.measure(MeasureSpec.makeMeasureSpec((w / scale).toInt(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(natural, MeasureSpec.EXACTLY))
            }
            setMeasuredDimension(width, geometry.height)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            cells.forEachIndexed { index, cell ->
                val bounds = geometry.bounds(cell)
                val child = getChildAt(index)
                val x = (bounds.left + bounds.right - child.measuredWidth) / 2
                val y = (bounds.top + bounds.bottom - child.measuredHeight) / 2
                child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            }
        }
    }

    private fun homeRows() = Store.int("homeRows",5).coerceIn(2,10)
    private fun dockRows() = Store.int("dockRows",1).coerceIn(1,3)

    private fun homeGrid(body: LinearLayout, scroll: HomeScroll, targetPage: Int, items: List<JSONObject>) {
        val columns = homeColumns()
        val positions = CellMap(items, homeRows(), columns)
        val preceding = (0 until body.childCount).map(body::getChildAt)
        val grid = PositionedHomeGrid(columns, positions.rows) {
            scroll.viewportHeight - body.paddingTop - body.paddingBottom - preceding.sumOf {
                val lp = it.layoutParams as ViewGroup.MarginLayoutParams
                it.measuredHeight + lp.topMargin + lp.bottomMargin
            }
        }
        val selection = choosing
        val lockEmpty = Store.bool("doubleTapEmptyLock")
        val announceEmpty = Store.bool("announceEmptyCells", false)
        for (r in 0 until positions.rows) for (c in 0 until columns) {
            val cell = PocoLayout.Cell(r,c)
            val item = positions.at(cell)
            val span = item?.let { positions.cell(it) } ?: cell
            val zone = DrawerDropZone(targetPage, false, item, cell)
            if (selection != null) {
                val label = describe(zone, hints = false)
                val button = compactButton(if (item != null) itemLabel(item) else "+") {
                    if (item != null && item.optString("kind") == "folder" && selection.key.isNotBlank())
                        chooseFolderPosition(selection, item)
                    else place(selection,zone)
                }.apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    contentDescription = label
                    isFocusable = true
                    customActions(this, listOf(
                        tr("Previous page","Предыдущая страница","Саҳифаи пеш") to { turnPage(-1) },
                        tr("Next page","Следующая страница","Саҳифаи навбатӣ") to { turnPage(1) },
                        getString(android.R.string.cancel) to { finishChoosing() }))
                }
                grid.addCell(button, cell)
            } else if (item == null) {
                if (lockEmpty) grid.addCell(emptyLockCell(zone, announceEmpty), cell)
                else if (announceEmpty) grid.addCell(emptyInfoCell(zone), cell)
            } else if (span.row == r && span.col == c) {
                val view = when (item.optString("kind")) {
                    "widget" -> hosted(item)
                    "folder" -> folderTile(item)
                    else -> tile(item.optString("key"), item)
                }
                grid.addCell(view,span)
            }
        }
        if (!locked()) drawerDropZones[grid] = DrawerDropZone(targetPage, positions = positions)
        body.addView(grid, LinearLayout.LayoutParams(-1, -2))
        if (selection == null) {
            body.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // Children get first refusal. A gesture on the background needs no actionable node.
            val backgroundPress = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onLongPress(e: MotionEvent) = homeMenu()
            })
            body.setOnTouchListener { _, event -> backgroundPress.onTouchEvent(event) }
        }
    }

    private val lockCells = java.util.WeakHashMap<View, Boolean>()
    private fun onEmptyLockCell(x: Float, y: Float): Boolean = lockCells.keys.any {
        it.isShown && onScreen(it)?.contains(x.toInt(), y.toInt()) == true
    }

    private fun emptyInfoCell(zone: DrawerDropZone): View = View(this@HomeActivity).apply {
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = describe(zone, hints = false)
    }

    private fun emptyLockCell(zone: DrawerDropZone, readable: Boolean): View = object : View(this@HomeActivity) {
        private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                performLauncherAction("lock")
                return true
            }
            override fun onLongPress(e: MotionEvent) = homeMenu()
        })
        init {
            lockCells[this] = true
            if (readable) {
                isFocusable = true
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = describe(zone, hints = false) + ". " + tr(
                    "Double-tap to turn off the screen",
                    "Нажмите дважды, чтобы выключить экран",
                    "Барои хомӯш кардани экран ду бор ламс кунед"
                )
                setOnClickListener { performLauncherAction("lock") }
            } else {
                isFocusable = false
                isClickable = false
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        override fun onTouchEvent(event: MotionEvent) =
            if (a11y.isTouchExplorationEnabled) super.onTouchEvent(event) else taps.onTouchEvent(event)
    }

    private fun renderDock(parent: LinearLayout) {
        val dock = column().apply {
            val choice = Store.text("dockColor")
            val color = runCatching { Color.parseColor(choice) }.getOrDefault(palette.surface)
            val alpha = Store.int("dockOpacity", if (choice.isBlank()) 0 else 92).coerceIn(0, 100) * 255 / 100
            background = card((color and 0x00ffffff) or (alpha shl 24), Store.int("dockCorner", 14).coerceIn(0, 32))
            elevation = if (alpha > 0 && Store.bool("dockShadow", true)) dp(8).toFloat() else 0f
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        parent.addView(dock)
        val dockPages = dockPages()
        dockPage = dockPage.coerceIn(0, dockPages - 1)
        val items = layoutCache.filter { location(it, dockPage, true) }
        val columns = dockColumns()
        val noRows = dockRows()
        val positions = CellMap(items, noRows, columns)
        val configured = dp(Store.int("dockHeight", 74).coerceIn(60, 120))
        val compact = dp(Store.int("iconSize", 54).coerceIn(24, 68) + 6)
        val ideal = tileHeight()
        val rowHeight = maxOf(ideal, configured) - if (Store.bool("dockLabels")) 0 else ideal - compact
        val maxDockHeight = (resources.displayMetrics.heightPixels * 0.48f).toInt().coerceAtLeast(dp(120))
        val gridHeight = (rowHeight * positions.rows).coerceAtMost(maxDockHeight)
        val dockGrid = PositionedHomeGrid(columns, positions.rows) { gridHeight }
        val announceEmpty = Store.bool("announceEmptyCells", false)
        for (r in 0 until positions.rows) for (c in 0 until columns) {
            val cell = PocoLayout.Cell(r, c)
            val item = positions.at(cell)
            if (item == null) {
                if (announceEmpty) dockGrid.addCell(emptyInfoCell(DrawerDropZone(dockPage, true, null, cell)), cell)
                continue
            }
            val span = positions.cell(item) ?: continue
            if (span.row != r || span.col != c) continue
            val cellView = when (item.optString("kind")) {
                "widget" -> hosted(item)
                "folder" -> folderTile(item)
                else -> tile(item.optString("key"), item)
            }
            dockGrid.addCell(cellView, span)
        }
        if (!locked()) drawerDropZones[dockGrid] = DrawerDropZone(dockPage, true, positions = positions)
        dock.addView(dockGrid, LinearLayout.LayoutParams(-1, -2))
        if (Store.bool("dockDrawer") || Store.bool("dockSearch") || dockPages > 1) {
            val controls = row().apply { gravity = Gravity.CENTER }
            if (Store.bool("dockDrawer")) controls.addView(iconButton(R.drawable.ui_up,
                tr("App drawer", "Меню приложений", "Рӯйхати барномаҳо"), homeControlColor()) { openDrawer(false) },
                LinearLayout.LayoutParams(dp(48), dp(48)))
            if (Store.bool("dockSearch")) controls.addView(iconButton(R.drawable.ui_search, searchName(), homeControlColor()) { openDrawer(true) },
                LinearLayout.LayoutParams(dp(48), dp(48)))
            if (dockPages > 1) controls.addView(iconButton(R.drawable.ui_next,
                if (Store.bool("dockIndicator", true)) dockAnnouncement()
                else tr("Next dock page", "Следующая страница док-бара", "Саҳифаи навбатии лавҳа"), homeControlColor()) {
                    switchDock(1, fromButton = true)
                }.also { dockNext = it }, LinearLayout.LayoutParams(dp(48), dp(48)))
            dock.addView(controls)
        }
    }

    private fun dockColumns() = Store.int("dockColumns", Store.int("homeColumns", 4)).coerceIn(2, 7)

    private data class DrawerRow(val identity: String, val label: String, val appKey: String? = null,
                                 val action: (() -> Unit)? = null, val divider: Boolean = false,
                                 val folder: JSONObject? = null, val generation: Long = 0,
                                 val iconVersion: Long = 0, val memberVersions: List<Long>? = null)

    private inner class DrawerHolder(val frame: FrameLayout) : RecyclerView.ViewHolder(frame) {
        var bound: String? = null
    }

    private inner class DrawerAdapter : ListAdapter<DrawerRow,DrawerHolder>(object : DiffUtil.ItemCallback<DrawerRow>() {
        override fun areItemsTheSame(oldItem: DrawerRow, newItem: DrawerRow) = oldItem.identity == newItem.identity
        override fun areContentsTheSame(oldItem: DrawerRow, newItem: DrawerRow) =
            oldItem.generation == newItem.generation && oldItem.iconVersion == newItem.iconVersion &&
                oldItem.memberVersions == newItem.memberVersions && oldItem.label == newItem.label && oldItem.appKey == newItem.appKey && oldItem.divider == newItem.divider &&
                oldItem.folder?.toString() == newItem.folder?.toString()
    }) {
        private val rowHeight = tileHeight()
        fun app(position: Int) = currentList.getOrNull(position)?.let { it.appKey != null || it.folder != null } == true
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = DrawerHolder(FrameLayout(this@HomeActivity).apply {
            layoutParams = RecyclerView.LayoutParams(-1,-2)
        })
        override fun onBindViewHolder(holder: DrawerHolder, position: Int) {
            val entry = getItem(position)
            val frame = holder.frame
            val fingerprint = "${entry.identity}|${entry.label}|${entry.folder}|${iconGeneration.get()}|${iconVersions[entry.appKey.orEmpty()]}"
            if (holder.bound == fingerprint && entry.folder == null && entry.action == null) {
                frame.getChildAt(0)?.let(::refreshBadge)
                return
            }
            holder.bound = fingerprint
            frame.removeAllViews()
            val tileHeight = rowHeight
            if (entry.appKey != null) frame.addView(tile(entry.appKey).apply {
                (this as TileColumn).identity = entry.identity
            }, FrameLayout.LayoutParams(-1, tileHeight))
            else if (entry.folder != null) frame.addView(folderTile(entry.folder, drawer = true), FrameLayout.LayoutParams(-1, tileHeight))
            else if (entry.divider) frame.addView(View(this@HomeActivity).apply {
                setBackgroundColor(palette.secondary)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },FrameLayout.LayoutParams(-1,dp(1)))
            else if (entry.action == null) frame.addView(text(entry.label,19f,true),FrameLayout.LayoutParams(-1,-2))
            else {
                val column = column()
                column.button(entry.label) {
                    val current = holder.bindingAdapterPosition
                    if (current != RecyclerView.NO_POSITION) currentList[current].action?.invoke()
                }
                frame.addView(column,FrameLayout.LayoutParams(-1,-2))
            }
        }
    }

    private fun searchName() = tr("Search apps", "Поиск приложений", "Ҷустуҷӯи барномаҳо")

    private fun searchCapsule(field: View, color: Int = palette.title) = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        background = card(if (color == Color.WHITE && Store.bool("wallpaper", true)) 0x44000000
            else (palette.surface and 0x00ffffff) or 0xea000000.toInt(), 28)
        setPadding(dp(7), 0, dp(4), 0)
        val searchIcon = ImageView(this@HomeActivity).apply {
            setImageResource(R.drawable.ui_search)
            scaleType = ImageView.ScaleType.CENTER
            setColorFilter(color)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(searchIcon, LinearLayout.LayoutParams(dp(36), dp(48)))
        addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        if (Store.bool("screenSearchBar")) addView(iconButton(R.drawable.ui_screen_search, ScreenSearch.label(this@HomeActivity), color) {
            ScreenSearch.launch(this@HomeActivity)
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    private inner class LetterRail(private val chooseLetter: () -> Unit, private val jump: (String) -> Unit) : View(this@HomeActivity) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER }
        private var last: String? = null
        var letters: List<String> = emptyList()
            set(value) {
                field = value
                visibility = if (value.isEmpty()) GONE else VISIBLE
                invalidate()
            }

        init {
            contentDescription = tr("Alphabet index", "Алфавитный указатель", "Феҳристи алифбо")
            isFocusable = true
            setOnClickListener { chooseLetter() }
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (letters.isEmpty() || height == 0 || a11y.isTouchExplorationEnabled) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    parent.requestDisallowInterceptTouchEvent(true)
                    val index = (event.y / height * letters.size).toInt().coerceIn(0, letters.lastIndex)
                    val letter = letters[index]
                    if (letter != last) { last = letter; jump(letter); invalidate() }
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        last = null
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> { last = null; invalidate(); return true }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            if (letters.isEmpty()) return
            val step = height.toFloat() / letters.size
            paint.textSize = minOf(dp(12).toFloat(), step * .82f)
            val middle = (paint.ascent() + paint.descent()) / 2
            letters.forEachIndexed { i, letter ->
                paint.color = if (letter == last) palette.accent else palette.secondary
                canvas.drawText(letter, width / 2f, step * (i + .5f) - middle, paint)
            }
        }
    }

    // The view hierarchy depends on presentation only. Inventory, tabs, labels and
    // frequent apps are updated independently through the existing ListAdapter.
    private fun currentDrawerStyle(): List<Any?> = listOf(
        palette, resources.configuration.locales[0], locked(), font(),
        Store.int("drawerColumns", 4), Store.bool("drawerSearchTop"), Store.bool("screenSearchBar"),
        Store.text("drawerColor"), Store.int("drawerOpacity", 100), Store.bool("drawerBlur"),
        Store.text("drawerLegacyBackdrop", "dim"), Store.text("drawerOverscroll", "system"),
        Store.int("iconSize", 54), Store.text("iconShape", "default"), Store.text("iconBack"),
        Store.bool("dynamicIcons"), Store.bool("styleLegacyIcons", true),
        Store.int("labelSize", 13), Store.int("labelLines", 1), Store.text("labelColor"),
        Store.int("fontStyle", 0), Store.bool("labelShadow", true), Store.bool("folderTitles", true),
        Store.int("folderCorner", 36), Store.bool("badges"), Store.bool("badgeNumber"),
        Store.text("badgeColor"), Store.text("badgePosition"), Store.bool("badgeLeft"), Store.int("badgeSize", 13)
    )

    private fun drawer(search: Boolean = false) {
        val start = SystemClock.elapsedRealtime()
        val cached = drawerLayer != null
        val opening = !applications
        if (opening) {
            readerFocus.cancel()
            drawerOrigin = null
        }
        applications = true
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        launcherMount?.requestApplyInsets()
        homeLayer?.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        homePager?.isUserInputEnabled = false
        if (!cached) buildDrawer()
        val outer = drawerLayer ?: return
        closingDrawer = false
        drawerDragging = false
        outer.animate().cancel()
        outer.translationY = 0f
        if (opening || !cached) {
            drawerBackdrop?.let { image ->
                image.setImageBitmap(homeLayer?.let { runCatching { blurSurface(it) }.getOrNull() })
            }
        }
        outer.visibility = View.VISIBLE
        applyWindow()
        if (search) {
            val query = drawerSearch ?: return
            query.requestFocus()
            query.post {
                if (root === outer && query.hasFocus() && !closingDrawer) {
                    getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        .showSoftInput(query, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
        } else if (opening || !cached) outer.requestFocus()
        if (Diagnostics.enabled && opening) measureFrame(outer, "Drawer cached=$cached", start)
    }

    private fun buildDrawer() {
        drawerStyle = currentDrawerStyle()
        val outer = FrameLayout(this).apply {
            isFocusableInTouchMode = true
            // Consume touches in empty areas without creating a screen reader stop.
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val color = runCatching { Color.parseColor(Store.text("drawerColor")) }.getOrDefault(palette.background)
        val effect = Store.text("drawerLegacyBackdrop","dim")
        val useBlur = if (Build.VERSION.SDK_INT >= 31) Store.bool("drawerBlur") else effect == "blur"
        val opacity = Store.int("drawerOpacity",100).coerceIn(0,100)
        val shade = when {
            useBlur -> minOf(opacity,84)
            Build.VERSION.SDK_INT < 31 && effect == "dim" -> maxOf(opacity,80)
            else -> opacity
        } * 255 / 100
        if (Build.VERSION.SDK_INT < 31 && useBlur) {
            outer.addView(ImageView(this).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                scaleType = ImageView.ScaleType.FIT_XY
                drawerBackdrop = this
            },FrameLayout.LayoutParams(-1,-1))
        }
        val content = column().apply { setBackgroundColor((color and 0xffffff) or (shade shl 24)) }
        outer.addView(content,FrameLayout.LayoutParams(-1,-1))
        drawerContent = content
        drawerLayer = outer
        mountLauncherContent(outer)
        val header = row().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(4), 0) }
        val tabsRow = row()
        val tabStrip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabsRow)
        }
        header.addView(tabStrip, LinearLayout.LayoutParams(0, dp(53), 1f))
        val options = iconButton(R.drawable.ui_settings, tr("App drawer options", "Настройки меню приложений", "Танзими рӯйхати барномаҳо")) { drawerMenu() }
        customActions(options, listOf(tr("Back to home", "Вернуться на рабочий стол", "Бозгашт ба мизи корӣ") to { closeDrawer() }))
        header.addView(options, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.addView(header)
        val query = input(searchName()).apply {
            isSingleLine = true
            setTextColor(palette.title)
            setHintTextColor(palette.secondary)
            background = null
            setPadding(0, dp(8), dp(5), dp(8))
        }
        drawerSearch = query
        val capsule = searchCapsule(query)
        val searchParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(6), dp(14), dp(8)) }
        val top = Store.bool("drawerSearchTop")
        if (top) content.addView(capsule, searchParams)
        fun groupNames(groups: List<JSONObject>): List<Pair<String,String>> {
            val work = if (apps.any { it.info.user != Process.myUserHandle() })
                listOf("work" to tr("Work profile","Рабочий профиль","Профили корӣ")) else emptyList()
            return listOf("" to tr("All","Все","Ҳама")) + work +
                groups.filterNot { it.optBoolean("folder") }.map { it.optString("id") to it.optString("name") }
        }
        var shownTabs = emptyList<Pair<String, String>>()
        val tabButtons = mutableMapOf<String, Pair<Button, View>>()
        fun updateTabs(names: List<Pair<String, String>>) {
            if (shownTabs != names) {
                shownTabs = names
                tabButtons.clear()
                tabsRow.removeAllViews()
                names.forEach { (id, label) ->
                    val column = column()
                    val chip = compactButton(label) {
                        activeTab = id
                        drawerScroll = 0
                        drawerOffset = 0
                        if (query.text.isNotEmpty()) query.setText("")
                        drawerRefresh?.invoke()
                        (drawerList?.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(0, 0)
                    }.apply { setPadding(dp(14), 0, dp(14), 0); background = ripple() }
                    val line = View(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                    column.addView(chip, LinearLayout.LayoutParams(-2, dp(48)))
                    column.addView(line, LinearLayout.LayoutParams(-1, dp(2)))
                    tabsRow.addView(column)
                    tabButtons[id] = chip to line
                }
            }
            tabButtons.forEach { (id, views) ->
                val selected = activeTab == id
                views.first.isSelected = selected
                views.first.setTextColor(if (selected) palette.accent else palette.title)
                views.second.setBackgroundColor(if (selected) palette.accent else Color.TRANSPARENT)
            }
        }
        val model = DrawerAdapter()
        val columns = Store.int("drawerColumns",4).coerceIn(2,7)
        val grid = GridLayoutManager(this,columns).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (model.app(position)) 1 else columns
            }
        }
        val view = RecyclerView(this).apply {
            itemAnimator = null
            setItemViewCacheSize(40)
            layoutManager = grid
            adapter = model
            isVerticalScrollBarEnabled = true
            setPadding(dp(9),0,dp(9),dp(12))
            clipToPadding = false
            overScrollMode = if (Store.text("drawerOverscroll","system") == "off") View.OVER_SCROLL_NEVER else View.OVER_SCROLL_IF_CONTENT_SCROLLS
            if (Store.text("drawerOverscroll") == "glow") edgeEffectFactory = object : RecyclerView.EdgeEffectFactory() {
                override fun createEdgeEffect(view: RecyclerView, direction: Int): android.widget.EdgeEffect =
                    android.widget.EdgeEffect(this@HomeActivity).apply { this.color = palette.accent }
            }
        }
        drawerList = view
        val alphabet = DrawerAlphabet(language())
        var anchors = emptyMap<String,Int>()
        var terms = ""
        fun jump(letter: String) {
            val index = anchors[letter] ?: return
            val identity = model.currentList.getOrNull(index)?.identity ?: return
            grid.scrollToPositionWithOffset(index, 0)
            if (screenReaderActive()) readerFocus.afterLayout(view) {
                if (drawerList !== view || terms.isNotBlank() || view.hasPendingAdapterUpdates()) return@afterLayout null
                val position = anchors[letter] ?: return@afterLayout null
                val holder = view.findViewHolderForAdapterPosition(position) as? DrawerHolder
                (holder?.frame?.getChildAt(0) as? TileColumn)?.takeIf { it.identity == identity }
            }
        }
        val rail = LetterRail({
            val letters = anchors.keys.toList()
            if (letters.isNotEmpty()) choose(tr("Alphabet", "Алфавит", "Алифбо"), letters) { jump(letters[it]) }
        }, ::jump)
        jumpSection = { key,step ->
            val sections = anchors.keys.toList()
            val at = sections.indexOf(alphabet.section(appName(key)))
            if (at >= 0) sections.getOrNull(at + step)?.let(::jump)
        }
        fun adjacent(step: Int) {
            val index = grid.findFirstVisibleItemPosition()
            val sections = anchors.entries.toList()
            val here = sections.indexOfLast { it.value <= index }
            sections.getOrNull(here + step)?.let { jump(it.key) }
        }
        customActions(rail,listOf(
            tr("Previous letter","Предыдущая буква","Ҳарфи пешина") to { adjacent(-1) },
            tr("Next letter","Следующая буква","Ҳарфи навбатӣ") to { adjacent(1) }
        ))
        val layout = row()
        layout.addView(view, LinearLayout.LayoutParams(0, -1, 1f))
        layout.addView(rail, LinearLayout.LayoutParams(dp(27), -1))
        content.addView(layout, LinearLayout.LayoutParams(-1, 0, 1f))
        if (!top) content.addView(capsule, searchParams)
        view.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recycler: RecyclerView, dx: Int, dy: Int) {
                if (!Store.bool("drawerRemember",true) || terms.isNotBlank()) return
                val first = grid.findFirstVisibleItemPosition()
                if (first >= 0) {
                    drawerScroll = first
                    drawerOffset = grid.findViewByPosition(first)?.top ?: 0
                }
            }
        })
        val empty = listOf(DrawerRow("empty", tr("No matches","Ничего не найдено","Натиҷа ёфт нашуд")))
        var generation = 0
        var allRows = emptyList<DrawerRow>()
        var searchRows = emptyList<DrawerRow>()
        var letters = emptyMap<String, Int>()
        var folders = emptyList<DrawerRow>()
        var alphabetical = emptyList<DrawerRow>()
        var recent = emptyList<DrawerRow>()

        fun filter(term: String, restore: Boolean) {
            val gen = ++generation
            terms = term
            val rows = if (term.isBlank()) allRows else alphabet.search(searchRows, term) { it.label }
            val result = rows.ifEmpty { empty }
            val oldPos = drawerScroll
            val oldOffset = drawerOffset
            model.submitList(result) {
                if (gen != generation || drawerList !== view) return@submitList
                anchors = if (term.isBlank()) letters else emptyMap()
                rail.letters = anchors.keys.toList()
                if (restore && Store.bool("drawerRemember",true) && term.isBlank()) {
                    grid.scrollToPositionWithOffset(oldPos.coerceIn(0,result.lastIndex),oldOffset)
                } else if (!restore || term.isBlank()) grid.scrollToPositionWithOffset(0,0)
            }
        }

        fun composeRows(force: Boolean) {
            val next = if (activeTab.isEmpty() && Store.bool("frequent")) alphabetical
                .map { it to Store.runtime.getInt("uses_${it.appKey}", 0) }
                .filter { it.second > 0 }.sortedByDescending { it.second }.take(4)
                .map { it.first.copy(identity = "recent:${it.first.appKey}") } else emptyList()
            if (!force && next == recent) return
            recent = next
            val prefix = folders.toMutableList()
            if (recent.isNotEmpty()) {
                prefix += DrawerRow("frequent",tr("Frequently used","Часто используемые","Барномаҳои серистифода"))
                prefix += recent
                if (Store.bool("frequentDivider",true)) prefix += DrawerRow("divider","",divider = true)
            }
            val byLetter = linkedMapOf<String,Int>()
            alphabetical.forEachIndexed { index, row ->
                byLetter.putIfAbsent(alphabet.section(row.label), prefix.size + index)
            }
            letters = byLetter
            allRows = prefix + alphabetical
            if (force || terms.isBlank()) filter(query.text.toString(), true)
        }

        fun update() {
            val groups = tabs()
            val labels = groupNames(groups)
            if (labels.none { it.first == activeTab }) activeTab = ""
            updateTabs(labels)
            val current = groups.firstOrNull { it.optString("id") == activeTab }
            val tabsKeys = groups.filterNot { it.optBoolean("folder") }.flatMap(::members).toSet()
            val selected = current?.let(::members)?.toSet().orEmpty()
            val version = iconGeneration.get()
            val searchable = mutableListOf<DrawerRow>()
            val visible = mutableListOf<DrawerRow>()
            for (app in apps) {
                if (Store.bool("hideIconPacks") && app.info.applicationInfo.packageName in iconPacks) continue
                val hidden = Store.bool("hide_${app.key}")
                if (hidden && Store.bool("searchHidden",true)) continue
                val row = DrawerRow("app:${app.key}", appName(app.key), app.key,
                    generation = version, iconVersion = iconVersions[app.key] ?: 0L)
                searchable += row
                if (!hidden && when {
                    activeTab == "work" -> app.info.user != Process.myUserHandle()
                    current != null -> app.key in selected
                    Store.bool("hideTabbed") -> app.key !in tabsKeys
                    else -> true
                }) visible += row
            }
            searchRows = searchable
            folders = if (activeTab.isNotEmpty()) emptyList() else groups.filter { it.optBoolean("folder") }.map { folder ->
                DrawerRow("folder:${folder.optString("id")}", folder.optString("name"), folder = folder,
                    generation = version, memberVersions = members(folder).map { iconVersions[it] ?: 0L })
            }
            alphabetical = alphabet.sorted(visible) { it.label }
            composeRows(true)
        }
        drawerRefresh = ::update
        refreshFrequent = { composeRows(false) }
        query.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?,start: Int,count: Int,after: Int) = Unit
            override fun onTextChanged(s: CharSequence?,start: Int,before: Int,count: Int) =
                filter(s.toString(), restore = s.isNullOrBlank())
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        update()
    }

    private data class DrawerDropZone(val page: Int, val dock: Boolean = false, val item: JSONObject? = null,
        val cell: PocoLayout.Cell = PocoLayout.Cell(0,0), val positions: CellMap? = null)

    private fun mountLauncherContent(content: View) {
        val mount = launcherMount ?: FrameLayout(this).also { view ->
            launcherMount = view
            readerFocus.observe(view)
            // Page and pending widget actions are stored separately. Never parcel RemoteViews or pager children.
            view.isSaveFromParentEnabled = false
            view.setOnDragListener { _, event -> handleDrawerDrag(view, event) }
            safeContent(view) { applications }
        }
        mount.addView(content, if (content === homeLayer) 0 else -1, FrameLayout.LayoutParams(-1, -1))
    }

    private var folderPanel: FolderDropPanel? = null
    private var reorderedFolder: JSONObject? = null
    private var hoverZone: DrawerDropZone? = null
    private var dragHost: FrameLayout? = null
    private val openHoveredFolder = Runnable {
        val source = activeDrawerDrag
        val expected = hoverZone
        if (source != null && expected != null && expected == zoneAt(dragX, dragY) && !locked()) {
            expected.item?.let { showDropFolder(source, it, false) }
        }
    }

    private fun cancelHover() {
        handler.removeCallbacks(openHoveredFolder)
        hoverZone = null
    }

    private fun closeDropFolder() {
        cancelHover()
        folderPanel?.close()
        folderPanel = null
    }

    private fun folderDrop(source: DrawerDrag, folder: JSONObject, drawer: Boolean): FolderDrop {
        val target = FolderMember(folder.getString("id"), drawer)
        val keys = selection?.items?.map { it.key } ?: listOf(source.key)
        return FolderDrop(target, folder.optString("name"), members(folder), source.key, source.member == target, keys)
    }

    private fun showDropFolder(source: DrawerDrag, folder: JSONObject, drawer: Boolean) {
        val host = dragHost ?: return
        clearDrawerDragEdge()
        closeDropFolder()
        spokenTarget = null
        val drop = folderDrop(source, folder, drawer)
        if (!drop.reorder && drop.keys.any { it in drop.original }) {
            speakDrag(tr("Already in this folder", "Уже в этой папке", "Аллакай дар ин ҷузвдон аст"))
            return
        }
        folderPanel = FolderDropPanel(this, host, drop, tileHeight() + dp(18),
            icon = { tile(it, member = drop.target, preview = true) },
            label = { drop.label(this, it, ::appName) }, speak = ::speakDrag,
            leave = {
                closeDropFolder()
                if (source === activeDrawerDrag && !applications) trackDropTarget(source)
            }).also { it.show(dragX, dragY) }
    }

    private fun chooseFolderPosition(source: DrawerDrag, folder: JSONObject, drawer: Boolean = false) {
        val drop = folderDrop(source, folder, drawer)
        val positions = (0..drop.remaining.size).map { drop.label(this, it, ::appName) }
        choose(drop.title, positions, drop.current) { commitFolderDrop(source, drop, it) }
    }

    private fun commitFolderDrop(source: DrawerDrag, drop: FolderDrop, index: Int): Boolean {
        if (locked()) return false
        if (selection != null) return commitGroup(GroupTarget.Folder(drop, index))
        val keys = drop.insert(index)
        if (keys == null) {
            feedback(tr("Already in this folder", "Уже в этой папке", "Аллакай дар ин ҷузвдон аст"))
            return false
        }
        val rows = itemRows().toMutableList()
        val groups = if (drop.target.drawer || source.member?.drawer == true) tabs().toMutableList() else null
        val destination = if (drop.target.drawer) groups ?: return false else rows
        val folder = destination.firstOrNull { it.optString("id") == drop.target.id }
        if (folder == null || members(folder) != drop.original) {
            feedback(tr("Folder changed. Try again", "Состав папки изменился. Повторите попытку",
                "Ҷузвдон тағйир ёфт. Бори дигар кӯшиш кунед"))
            return false
        }
        val key = source.key
        val name = appName(key)
        if (!drop.reorder) {
            // Freeze implicit cells before removing a shortcut or the last member of another folder.
            fun pin(item: JSONObject) {
                val dock = isDockItem(item)
                CellMap(rows.filter { location(it, item.optInt("page"), dock) },
                    if (dock) dockRows() else homeRows(), if (dock) dockColumns() else homeColumns()).pin()
            }
            source.id?.let { id ->
                val item = rows.firstOrNull { it.optString("id") == id && it.optString("key") == key } ?: return false
                pin(item)
                rows.remove(item)
            }
            source.member?.let { member ->
                if (!member.drawer) rows.firstOrNull { it.optString("id") == member.id }?.let(::pin)
                if (!member.detach(if (member.drawer) groups ?: return false else rows, key)) return false
            }
            preserveMemberTargets(folder, keys)
        }
        folder.put("members", JSONArray(keys))
        if (drop.target.drawer && drop.reorder) Store.write("tabs", destination.jsonArray())
        else saveItems(rows, groups = groups)
        if (groups != null) drawerRefresh?.invoke()
        if (choosing != null) finishChoosing(completed = true)
        if (drop.reorder && activeDrawerDrag != null) reorderedFolder = folder
        if (drop.reorder && activeDrawerDrag == null && folderId == drop.target.id) {
            folderKey = key
            folderDialog?.let { displayFolder(it, folder, drop.target.drawer, key) }
        }
        val n = index + 1
        val title = drop.title
        handler.post {
            feedback(tr("“$name” in folder “$title”, position $n", "«$name» в папке «$title», позиция $n",
                "«$name» дар ҷузвдони «$title», ҷойи $n"))
        }
        return true
    }

    private fun trackDropTarget(source: DrawerDrag) {
        val zone = zoneAt(dragX, dragY)
        val pager = homePager?.let(::onScreen)
        val inPager = pager?.contains(dragX, dragY) == true
        val folder = zone?.takeIf { it.item?.optString("kind") == "folder" && source.key.isNotBlank() }
        // At an outer column allow hovering over the folder's center. The outer rim still turns pages.
        val overFolder = !repeatingTurn && folder != null && pager != null && dragX in (pager.left + dp(26)) until (pager.right - dp(26))
        val step = if (inPager && pager != null && !overFolder)
            dragPageStep(dragX - pager.left, pager.width(), dp(60), page,
                if (page == pages - 1 && dragX >= pager.right - dp(60) && canExtend(source)) pages + 1 else pages) else 0
        if (step != drawerDragEdge) {
            clearDrawerDragEdge()
            drawerDragEdge = step
            if (step != 0) handler.postDelayed(turnDrawerDragPage, 375L)
        }
        setDockEdge(currentDockEdge())
        val hover = if (step == 0 && !swiping()) folder else null
        if (hoverZone != hover) {
            cancelHover()
            hoverZone = hover
            if (hover != null) handler.postDelayed(openHoveredFolder, 550L)
        }
        if (zone != spokenTarget && !swiping() && step == 0) {
            spokenTarget = zone
            if (zone != null && dragReader) speakDrag(describe(zone, hints = true))
        }
    }

    private fun handleDrawerDrag(mount: FrameLayout, event: DragEvent): Boolean {
        val source = event.localState as? DrawerDrag ?: return false
        if (source !== activeDrawerDrag) return false
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                dragHost = mount
                // Defer the view swap until Android has dispatched STARTED to the stable host.
                mount.post {
                    if (source === activeDrawerDrag && contentDrag && applications && !isDestroyed) {
                        showHome(announce = false)
                    }
                }
            }
            DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP -> {
                val origin = IntArray(2).also(mount::getLocationOnScreen)
                dragX = (event.x + origin[0]).toInt()
                dragY = (event.y + origin[1]).toInt()
                val release = event.action == DragEvent.ACTION_DROP
                if (release) {
                    clearDrawerDragEdge()
                    cancelHover()
                    if (locked()) return false
                }
                folderPanel?.let { panel ->
                    panel.move(dragX, dragY)
                    if (!release) return true
                    val index = panel.position()
                    closeDropFolder()
                    if (index != null) return commitFolderDrop(source, panel.drop, index)
                }
                if (applications) return !release
                if (release) return place(source, zoneAt(dragX, dragY) ?: return false)
                trackDropTarget(source)
            }
            DragEvent.ACTION_DRAG_EXITED -> {
                clearDrawerDragEdge()
                // EXITED has no coordinates. Do not mistake a brief excursion for a desktop target.
                cancelHover()
                folderPanel?.pause()
                spokenTarget = null
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                closeDropFolder()
                dragHost = null
                hiddenSource?.alpha = 1f
                hiddenSource = null
                clearDrawerDragEdge()
                activeDrawerDrag = null
                if (temporaryPage) {
                    temporaryPage = false
                    pages = Store.int("pages", 1).coerceIn(1, 20)
                    page = page.coerceIn(0, pages - 1)
                    syncPager()
                }
                handler.post { flushIdle() }
                spokenTarget = null
                dragReader = false
                contentDrag = false
                holdingTile = false
                selection?.let { group ->
                    if (group.drawer && !applications) drawer(false)
                    updateSelection()
                    if (!event.result) speakCancellation()
                }
            }
        }
        return true
    }

    private fun speakCancellation() {
        val label = tr("Move cancelled", "Перемещение отменено", "Интиқол бекор шуд")
        selection?.bar?.post { selection?.bar?.announceForAccessibility(label) }
    }

    private fun clearDrawerDragEdge() {
        setDockEdge(0)
        handler.removeCallbacks(turnDrawerDragPage)
        repeatingTurn = false
        drawerDragEdge = 0
    }

    private fun onScreen(view: View): android.graphics.Rect? {
        if (!view.isAttachedToWindow || !view.isShown) return null
        val bounds = android.graphics.Rect()
        if (!view.getLocalVisibleRect(bounds)) return null
        val origin = IntArray(2).also(view::getLocationOnScreen)
        bounds.offset(origin[0], origin[1])
        return bounds
    }

    private var spokenTarget: DrawerDropZone? = null
    private var dragReader = false
    private var choosing: DrawerDrag? = null
    private fun focusMode() = Store.text("readerPlacement","drag") == "focus"
    private fun pageLabel(at: Int): String {
        val p = at + 1
        return tr("Page $p of $pages","Страница $p из $pages","Саҳифаи $p аз $pages")
    }

    @Suppress("DEPRECATION")
    private fun speakDrag(message: String) {
        if (!dragReader) return
        val n = selection?.items?.size
        val prefix = if (n == null) "" else tr("Dragging $n items. ", "Перетаскивание $n элементов. ", "Кашидани $n унсур. ")
        (folderDialog?.window?.decorView ?: launcherMount)?.announceForAccessibility(prefix + message)
    }

    private fun zoneAt(x: Int, y: Int): DrawerDropZone? {
        for ((view,zone) in drawerDropZones) {
            if (zone.page != (if (zone.dock) dockPage else page) || onScreen(view)?.contains(x,y) != true) continue
            val grid = view as? PositionedHomeGrid
            if (grid != null) {
                val cell = grid.cellAtScreen(x, y) ?: continue
                return zone.copy(item = zone.positions?.at(cell), cell = cell)
            }
            if (zone.dock) return zone
        }
        return null
    }

    private fun coordinates(zone: DrawerDropZone): String {
        val r = zone.cell.row + 1
        val c = zone.cell.col + 1
        val p = zone.page + 1
        if (zone.dock) {
            val index = (r-1)*dockColumns()+c
            return tr("Dock, position $index, row $r, column $c", "Док-бар, позиция $index, строка $r, столбец $c",
                "Лавҳаи поён, ҷойи $index, сатри $r, сутуни $c")
        }
        return tr("Page $p, row $r, column $c","Страница $p, строка $r, столбец $c","Саҳифаи $p, сатри $r, сутуни $c")
    }

    private fun describe(zone: DrawerDropZone, hints: Boolean): String {
        val at = coordinates(zone)
        val target = zone.item ?: return "$at, " + tr("empty","пусто","холӣ")
        if (hints && selection != null) {
            val n = selection!!.items.size
            val title = itemLabel(target)
            if (selection!!.items.any { it.id == target.optString("id") }) return "$at, " + tr("selected","отмечено","қайд шуд")
            if (target.optString("kind") == "folder") return "$at. " + tr(
                "Folder “$title”. Release to add $n items or hold to choose a position",
                "Папка «$title». Отпустите, чтобы добавить $n элементов, или удерживайте для выбора позиции",
                "Ҷузвдони «$title». Барои иловаи $n унсур раҳо кунед ё барои интихоби ҷой нигоҳ доред")
            if (!zone.dock && target.optString("kind") != "widget") return "$at, $title. " +
                tr("Release to create a folder", "Отпустите, чтобы создать папку", "Барои сохтани ҷузвдон раҳо кунед")
        }
        val name = itemLabel(target)
        val canGroup = hints && activeDrawerDrag?.key?.isNotEmpty() == true && target.optString("id") != activeDrawerDrag?.id
        val description = when (target.optString("kind")) {
            "widget" -> tr("widget $name","виджет «$name»","виҷети «$name»")
            "folder" -> tr("folder $name","папка «$name»","ҷузвдони «$name»") +
                if (canGroup) tr(" — hold to choose a position or release to append",
                    " — удерживайте для выбора позиции или отпустите для добавления в конец",
                    " — барои интихоби ҷой нигоҳ доред ё барои илова ба охир раҳо кунед") else ""
            else -> "«$name»" + if (canGroup && activeDrawerDrag?.member == null && !zone.dock) tr(" — release to create a folder or move",
                " — отпустите, чтобы создать папку или переместить"," — барои сохтани ҷузвдон ё кӯчондан раҳо кунед") else ""
        }
        return "$at — $description"
    }

    private fun place(source: DrawerDrag, zone: DrawerDropZone): Boolean {
        if (locked()) return false
        if (selection != null) return placeGroup(source, zone)
        val rows = itemRows().toMutableList()
        val key = source.key
        val from = source.id?.let { id -> rows.firstOrNull { it.optString("id") == id } ?: return false }
        val name = from?.let(::itemLabel) ?: appName(key)
        fun map(at: Int, dock: Boolean) = CellMap(rows.filter { location(it,at,dock) },
            if (dock) dockRows() else homeRows(), if (dock) dockColumns() else homeColumns())
        val destination = map(zone.page,zone.dock)
        val target = destination.at(zone.cell)
        if (target?.optString("id") != zone.item?.optString("id") || target != null && target === from) return false
        if (target?.optString("kind") == "widget") {
            feedback(tr("Choose a free cell","Выберите свободную ячейку","Хонаи холиро интихоб кунед"))
            return false
        }
        val origin = from?.let { map(it.optInt("page"),isDockItem(it)) }
        origin?.pin()
        destination.pin()
        val oldPage = from?.optInt("page")
        val oldDock = from?.let(::isDockItem) == true
        val oldCell = from?.let { origin?.cell(it) }
        val snapshot = layoutCache
        var committed = false
        fun complete(message: String) {
            if (locked() || snapshot !== layoutCache) {
                feedback(tr("Layout changed. Try again","Разметка изменилась. Повторите попытку","Тарҳ тағйир ёфт. Бори дигар кӯшиш кунед"))
                return
            }
            val member = source.member
            val groups = if (member?.drawer == true) tabs().toMutableList() else null
            if (member != null && !member.detach(groups ?: rows, key)) return
            val change = saveItems(rows, groups = groups)
            if (groups != null) drawerRefresh?.invoke()
            committed = true
            if (choosing != null) finishChoosing(completed = true)
            val at = coordinates(if (zone.dock) zone else zone.copy(page = change.index(zone.page)))
            handler.post { feedback("$message. $at") }
        }
        fun group(folder: JSONObject) {
            if (key in members(folder)) {
                feedback(tr("Already in this folder","Уже в этой папке","Аллакай дар ин ҷузвдон аст"))
                return
            }
            val keys = members(folder) + key
            folder.put("members",JSONArray(keys))
            preserveMemberTargets(folder,keys)
            if (from != null) rows.remove(from)
            val title = folder.optString("name")
            complete(tr("$name added to folder $title","«$name» добавлено в папку «$title»","«$name» ба ҷузвдони «$title» илова шуд"))
        }
        if (target?.optString("kind") == "folder" && key.isNotBlank()) {
            val drop = folderDrop(source, target, false)
            return commitFolderDrop(source, drop, drop.remaining.size)
        }
        fun put(item: JSONObject, p: Int, dock: Boolean, cell: PocoLayout.Cell) {
            val k = item.optString("key")
            val kind = if (k.isEmpty()) "folder" else shortcutKindForKey(k, dock)
            item.put("page", p).put("kind", kind).put("row", cell.row).put("col", cell.col)
            if (dock && k.isEmpty()) item.put("dock", true) else item.remove("dock")
        }
        fun relocate() {
            if (key.isNotBlank() && destination.items.any { it !== from && it.optString("key") == key }) {
                feedback(tr("Already on this page","Уже на этой странице","Аллакай дар ин саҳифа аст"))
                return
            }
            if (target != null) {
                if (oldPage != null && oldCell != null) {
                    val other = target.optString("key")
                    if (other.isNotBlank() && origin?.items?.any { it !== target && it.optString("key") == other } == true) {
                        feedback(tr("Duplicate shortcut","Повтор ярлыка","Миёнабури такрорӣ"))
                        return
                    }
                    put(target,oldPage,oldDock,oldCell)
                } else {
                    val free = destination.vacancy()
                    if (free == null) {
                        feedback(tr("No free cell","Нет свободной ячейки","Хонаи холӣ нест"))
                        return
                    }
                    put(target,zone.page,zone.dock,free)
                }
            }
            val moved = from ?: JSONObject(importedTargets[key]?.toString() ?: "{}")
                .put("key",key).put("id",UUID.randomUUID().toString()).also { rows.add(it) }
            put(moved,zone.page,zone.dock,zone.cell)
            complete(if (from != null) tr("$name moved","«$name» перемещено","«$name» кӯчонда шуд")
                else tr("$name placed","«$name» размещено","«$name» ҷойгир шуд"))
        }
        // Folder drops finish synchronously so cancelling can always restore the original window.
        if (source.member != null && target != null) {
            feedback(tr("Choose a free cell or folder", "Выберите свободную ячейку или папку", "Хонаи холӣ ё ҷузвдонро интихоб кунед"))
            return false
        }
        if (target == null || zone.dock || key.isBlank()) {
            relocate()
            return committed
        } else {
            val create = tr("Create folder","Создать папку","Сохтани ҷузвдон")
            val moveLabel = if (from != null) tr("Swap positions","Поменять местами","Иваз кардани ҷойҳо")
                else tr("Move the other shortcut to a free cell","Сдвинуть другой ярлык в свободную ячейку","Миёнабури дигарро ба хонаи холӣ гузаронед")
            choose(itemLabel(target),listOf(create,moveLabel)) { index ->
                if (index == 1) relocate()
                else {
                    val folder = JSONObject().put("id",UUID.randomUUID().toString()).put("kind","folder").put("folder",true)
                        .put("name",tr("Folder","Папка","Ҷузвдон")).put("members",JSONArray(listOf(target.optString("key"))))
                    put(folder,zone.page,false,zone.cell)
                    rows[rows.indexOf(target)] = folder
                    group(folder)
                }
            }
        }
        return true
    }

    private fun startChoosing(key: String, item: JSONObject?, member: FolderMember? = null) {
        if (locked()) return
        folderDialog?.dismiss()
        if (applications) showHome(false)
        choosing = DrawerDrag(key, item?.optString("id"), member)
        page = page.coerceAtLeast(0)
        render()
        val name = appName(key)
        feedback(tr("Choose a cell for $name","Выберите ячейку для «$name»","Барои «$name» хона интихоб кунед") + ". " + pageLabel(page))
    }

    private fun finishChoosing(completed: Boolean = false) {
        val source = choosing
        choosing = null
        render()
        if (!completed && source != null) source.member?.let { member ->
            if (member.drawer) openDrawer(false)
            (if (member.drawer) tabs() else itemRows()).firstOrNull { it.optString("id") == member.id }
                ?.let { openFolder(it, member.drawer, source.key) }
        }
    }

    @Suppress("DEPRECATION")
    private fun announceNavigation(label: String) {
        if (!Store.bool("announceNavigation", true) || !screenReaderActive()) return
        root?.whenAttached { content ->
            content.post {
                if (root === content && content.isAttachedToWindow) {
                    Diagnostics.event("Accessibility", "Navigation announcement", label)
                    content.announceForAccessibility(label)
                }
            }
        }
    }

    private fun homeAnnouncement(): String {
        val title = tr("Home screen", "Главный экран", "Экрани асосӣ")
        val total = pages
        if (total <= 1) return title
        val position = page + 1
        return "$title, " + tr("page $position of $total", "страница $position из $total", "саҳифаи $position аз $total")
    }

    private var drawerOffset = 0
    private fun openDrawer(search: Boolean) {
        if (selection != null && activeDrawerDrag == null) endSelection()
        val opening = !applications
        drawer(search)
        if (opening) announceNavigation(tr("App drawer", "Меню приложений", "Рӯйхати барномаҳо"))
    }

    private fun tile(key: String, item: JSONObject? = null, member: FolderMember? = null,
        preview: Boolean = false): View {
        val label = appName(key)
        val source = DrawerDrag(key, item?.optString("id"), member)
        val web = key.startsWith("web:") && importedTargets.containsKey(key)
        val externalShortcut = (key.startsWith("pin:") || key.startsWith("legacy:")) && importedTargets.containsKey(key)
        val description = when {
            web -> label + ", " + tr("Web shortcut", "Веб-ярлык", "Миёнбури веб")
            externalShortcut -> label + ", " + tr("Shortcut", "Ярлык", "Миёнабур")
            else -> label
        }
        val view = TileColumn().apply {
            gravity = Gravity.CENTER
            isFocusable = !preview
            tag = key
            identity = item?.optString("id")?.takeIf { it.isNotBlank() } ?: "app:$key"
            contentDescription = description
            setPadding(dp(2), dp(4), dp(2), dp(2))
            if (!preview) {
                background = ripple()
                selectionSource = source
                setOnClickListener {
                    if (member != null) folderKey = key
                    if (selection != null) toggleSelection(source) else targetApp(key, onScreen(this))
                }
                setOnLongClickListener { appMenu(key, item, member); true }
            }
        }
        val app = importedApp(key) ?: appIndex[key]
        val image = ImageView(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val frame = IconFrame()
        val iconSize = dp(Store.int("iconSize", 54).coerceIn(24, 68))
        frame.addView(image, android.widget.FrameLayout.LayoutParams(-1, -1))
        val dynamic = if (Store.bool("dynamicIcons",false) && app != null && Store.text("icon_$key").isEmpty()) iconType(app) else null
        if (dynamic != null) {
            image.visibility = View.GONE
            frame.addView(DynamicIcon(this,dynamic == "calendar",palette.accent,palette.background),
                FrameLayout.LayoutParams(-1,-1))
        }
        val iconFrame = FrameLayout(this).apply {
            clipChildren = false
            addView(frame, FrameLayout.LayoutParams(-1,-1))
        }
        view.addView(iconFrame, LinearLayout.LayoutParams(iconSize, iconSize))
        bindBadge(view, iconFrame, view.contentDescription.toString(), listOf(key))
        val labelColor = runCatching { Color.parseColor(Store.text("labelColor")) }.getOrDefault(if (item != null && Store.bool("wallpaper", true)) Color.WHITE else palette.title)
        if (item == null || !isDockItem(item) || Store.bool("dockLabels")) view.addView(text(label, Store.int("labelSize", 13).coerceIn(10, 22).toFloat()).apply {
            setPadding(0, dp(2), 0, 0)
            gravity = Gravity.CENTER
            maxLines = Store.int("labelLines", 1).coerceIn(1, 2)
            ellipsize = android.text.TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            typeface = labelTypeface()
            setTextColor(if (member != null) Color.WHITE else labelColor)
            if (Store.bool("labelShadow", true)) setShadowLayer(2f, 0f, 1f, 0xaa000000.toInt())
        })
        if (key.startsWith("action:")) {
            image.setImageResource(actionIcon(key))
            if (key == "action:screenSearch") image.setColorFilter(if (item == null) palette.title else homeControlColor())
        }
        else if (dynamic == null) loadInto(image, key, frame)
        if (dynamic != null || key.startsWith("action:")) shapeIcon(frame,true)
        if (preview) return view
        view.refreshShape = { shapeIcon(frame,frame.tag == true) }
        view.refreshLabel = {
            val name = appName(key)
            val target = badgeTargets[view]
            target?.label = when {
                web -> name + ", " + tr("Web shortcut","Веб-ярлык","Миёнбури веб")
                externalShortcut -> name + ", " + tr("Shortcut","Ярлык","Миёнабур")
                else -> name
            }
            refreshBadge(view)
            (view.getChildAt(1) as? TextView)?.let { title ->
                title.text = name
                title.typeface = labelTypeface()
                title.textSize = Store.int("labelSize",13).coerceIn(10,22).toFloat()
                title.maxLines = Store.int("labelLines",1).coerceIn(1,2)
                val color = runCatching { Color.parseColor(Store.text("labelColor")) }.getOrDefault(
                    if (item != null && Store.bool("wallpaper",true)) Color.WHITE else palette.title)
                title.setTextColor(if (member != null) Color.WHITE else color)
                if (Store.bool("labelShadow",true)) title.setShadowLayer(2f,0f,1f,0xaa000000.toInt())
                else title.setShadowLayer(0f,0f,0f,0)
            }
        }
        customActions(view) { appOptions(key, item, member, reader = true) }
        view.syncSelection()
        if (!locked()) installDragSource(view, source)
        return view
    }

    private fun actionIcon(key: String): Int = when (key.substringAfter(':')) {
        "lock" -> android.R.drawable.ic_lock_lock
        "notifications" -> android.R.drawable.ic_dialog_email
        "screenSearch" -> R.drawable.ui_screen_search
        "search" -> android.R.drawable.ic_menu_search
        "settings" -> android.R.drawable.ic_menu_manage
        else -> R.drawable.ic_launcher
    }

    private inner class IconFrame : FrameLayout(this@HomeActivity) {
        var resizeMask: ((Int) -> Unit)? = null
        override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
            super.onSizeChanged(w,h,oldw,oldh)
            resizeMask?.invoke(minOf(w,h))
        }
    }

    private fun shapeIcon(frame: IconFrame, adaptive: Boolean) {
        frame.resizeMask = null
        frame.tag = adaptive
        val shape = Store.text("iconShape","default")
        val enabled = shape != "default" && (adaptive || Store.bool("styleLegacyIcons",true))
        frame.clipToOutline = enabled
        if (!enabled) {
            frame.background = null
            return
        }
        val fill = runCatching { Color.parseColor(Store.text("iconBack","#E2F2E8")) }.getOrDefault(palette.surface)
        val mask = card(fill, when (shape) { "circle" -> 60; "square" -> 1; else -> 11 })
        frame.background = mask
        fun resize(side: Int) {
            if (frame.background !== mask) return
            if (shape == "smooth") mask.cornerRadius = side * .265f
            if (shape == "drop") {
                val r = side / 2f
                mask.cornerRadii = floatArrayOf(r,r,r,r,dp(3).toFloat(),dp(3).toFloat(),r,r)
            }
            frame.invalidateOutline()
        }
        if (shape == "smooth" || shape == "drop") {
            resize(minOf(frame.width,frame.height))
            frame.resizeMask = ::resize
        }
    }

    private fun iconType(app: App): String? {
        val name = app.info.componentName.flattenToString().lowercase(java.util.Locale.ROOT)
        return when {
            Regex("(^|[./_])(calendar|calendaractivity)([./_]|$)").containsMatchIn(name) -> "calendar"
            Regex("(^|[./_])(deskclock|clock)([./_]|$)").containsMatchIn(name) -> "clock"
            else -> null
        }
    }

    private data class BadgeTarget(var label: String, val keys: List<String>, val text: WeakReference<TextView>, val folder: Boolean)
    private val badgeTargets = java.util.WeakHashMap<View, BadgeTarget>()

    private fun styleBadge(badge: TextView) {
        badge.background = card(runCatching { Color.parseColor(Store.text("badgeColor","#A42635")) }
            .getOrDefault(0xffa42635.toInt()),20)
        val position = Store.text("badgePosition",if (Store.bool("badgeLeft")) "topLeft" else "topRight")
        badge.layoutParams = FrameLayout.LayoutParams(-2,-2,
            (if (position.startsWith("bottom")) Gravity.BOTTOM else Gravity.TOP) or
                (if (position.endsWith("Left")) Gravity.LEFT else Gravity.RIGHT))
    }

    private fun bindBadge(view: View, frame: FrameLayout, label: String, keys: List<String>, folder: Boolean = false) {
        val badge = text("",11f).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setPadding(dp(3),0,dp(3),0)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        styleBadge(badge)
        frame.addView(badge)
        badgeTargets[view] = BadgeTarget(label,keys,WeakReference(badge),folder)
        refreshBadge(view)
    }

    private fun refreshBadge(view: View) {
        val target = badgeTargets[view] ?: return
        val badge = target.text.get() ?: return
        val badges = if (Store.bool("badges")) target.keys.mapNotNull { key ->
            (importedApp(key) ?: appIndex[key])?.let { it.info.componentName.packageName to it.info.user }
        }.distinct().mapNotNull(LauncherNotifications.badges::get) else emptyList()
        if (badges.isEmpty()) {
            badge.visibility = View.GONE
            if (view.contentDescription != target.label) view.contentDescription = target.label
            return
        }
        val counts = BadgeKind.entries.associateWith { kind ->
            badges.sumOf { (it.counts[kind] ?: 0).toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        val total = counts.values.sumOf(Int::toLong).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        badge.visibility = if (total > 0) View.VISIBLE else View.GONE
        val size = Store.int("badgeSize",13).coerceIn(8,22).toFloat()
        if (badge.textSize != android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,size,resources.displayMetrics))
            badge.textSize = size
        val number = if (Store.bool("badgeNumber")) if (total > 99) "99+" else total.toString() else "•"
        if (badge.text.toString() != number) badge.text = number
        val speech = if (target.folder && total > 0) listOf(badgeSpeech(BadgeKind.GENERAL, total))
            else counts.filterValues { it > 0 }.map { (kind, count) -> badgeSpeech(kind, count) }
        val description = (listOf(target.label) + speech).joinToString(", ")
        if (view.contentDescription != description) view.contentDescription = description
    }

    private fun refreshBadges() {
        if (swiping()) { badgesDue = true; return }
        badgesDue = false
        val current = LauncherNotifications.badges
        if (current === displayedBadges) return
        displayedBadges = current
        if (!Store.bool("badges")) return
        badgeTargets.keys.toList().forEach(::refreshBadge)
    }

    private data class IconPack(val name: String, val generation: Long, val resources: android.content.res.Resources,
                                val mapping: Map<String, String>)
    private var parsedPack: IconPack? = null

    @Synchronized
    private fun readIconPack(name: String): IconPack? {
        val generation = iconGeneration.get()
        parsedPack?.takeIf { it.name == name && it.generation == generation }?.let { return it }
        return runCatching {
            val source = packageManager.getResourcesForApplication(name)
            val mapping = mutableMapOf<String, String>()
            val id = source.getIdentifier("appfilter", "xml", name)
            if (id != 0) source.getXml(id).use { parser ->
                while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType != org.xmlpull.v1.XmlPullParser.START_TAG || parser.name != "item") continue
                    val component = parser.getAttributeValue(null, "component") ?: continue
                    val drawable = parser.getAttributeValue(null, "drawable") ?: continue
                    mapping.putIfAbsent(component, drawable)
                }
            }
            IconPack(name, generation, source, mapping).also { parsedPack = it }
        }.onFailure { Diagnostics.failure("Icons", it) }.getOrNull()
    }

    private fun loadIcon(app: App): Drawable? {
        val custom = Store.text("icon_${app.key}")
        if (custom.isNotEmpty() && custom != "original") {
            val drawable = runCatching { contentResolver.openInputStream(Uri.parse(custom))?.use { Drawable.createFromStream(it, null) } }
                .onFailure { Diagnostics.failure("Icons", it) }.getOrNull()
            if (drawable != null) return drawable
        }
        val requested = Store.text("iconPack")
        if (custom != "original" && requested.isNotEmpty()) {
            val pack = readIconPack(requested)
            val name = pack?.mapping?.get("ComponentInfo{${app.info.componentName.flattenToString()}}")
            if (pack != null && name != null) {
                val id = pack.resources.getIdentifier(name, "drawable", pack.name)
                val drawable = if (id == 0) null else runCatching { pack.resources.getDrawable(id, null) }
                    .onFailure { Diagnostics.failure("Icons", it) }.getOrNull()
                if (drawable != null) return drawable
            }
        }
        return runCatching { app.info.getIcon(resources.displayMetrics.densityDpi) }
            .onFailure { Diagnostics.failure("Icons", it) }.getOrNull()
    }

    private fun chooseApp(action: (String) -> Unit) {
        val choices = apps.map { it.key }
        choose(tr("Choose an app", "Выбрать приложение", "Интихоби барнома"), choices.map(::appName)) { action(choices[it]) }
    }

    private fun memberChoices(old: JSONObject): List<String> =
        (apps.map { it.key } + actionLabels().keys.map { "action:$it" } + members(old)).distinct()

    private fun members(row: JSONObject): List<String> = row.optJSONArray("members")?.let { array ->
        (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
    }.orEmpty()

    private fun editMembers(folder: JSONObject, save: (JSONObject) -> Unit) {
        val choices = memberChoices(folder)
        val existing = members(folder)
        val selected = choices.map { it in existing }.toBooleanArray()
        AlertDialog.Builder(this).setTitle(folder.optString("name"))
            .setMultiChoiceItems(choices.map(::appName).toTypedArray(), selected) { _, index, checked -> selected[index] = checked }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val updated = JSONObject(folder.toString())
                updated.put("members", JSONArray(choices.filterIndexed { index, _ -> selected[index] }))
                save(updated)
            }.show()
    }

    private fun titleField(label: String, current: String = "", save: (String) -> Unit) {
        val field = input(label, current)
        edit(label, listOf(field)) {
            val value = field.text.toString().trim().take(100)
            if (value.isEmpty()) {
                field.error = tr("Enter a name", "Введите название", "Номро ворид кунед")
                false
            } else { save(value); true }
        }
    }

    private fun compactPage() {
        if (locked() || page !in 0 until pages) return
        val rows = itemRows()
        CellMap(rows.filter { location(it, page, false) }, homeRows(), homeColumns()).compact()
        saveItems(rows)
        handler.post {
            feedback(tr("Icons on this page have been compacted", "Значки на странице упорядочены",
                "Нишонаҳои саҳифа мураттаб шуданд"))
        }
    }

    private fun homeMenu() {
        if (selection != null) return
        val actions = mutableListOf(
            tr("Launcher settings", "Настройки лаунчера", "Танзимоти лаунчер") to { settings() },
            tr("Layout profiles","Профили разметки","Профилҳои тарҳ") to { settings("layoutProfiles") }
        )
        actions += tr("Change wallpaper", "Сменить обои", "Иваз кардани замина") to {
            openSystem(Intent(Intent.ACTION_SET_WALLPAPER))
        }
        if (page >= 0 && !locked()) {
            actions += menuLabel("select") to { beginSelection(false) }
            actions += tr("Add to home", "Добавить на рабочий стол", "Илова ба мизи корӣ") to { addToHome() }
            actions += tr("Add to dock", "Добавить в док-бар", "Илова ба лавҳаи поён") to {
                val dockChoices = listOf(
                    tr("Application", "Приложение", "Барнома") to { chooseApp { addItem(it, true) } },
                    tr("Widget", "Виджет", "Виҷет") to { chooseWidget(forceDock = true) }
                )
                choose(tr("Add to dock", "Добавить в док-бар", "Илова ба лавҳаи поён"), dockChoices.map { it.first }) {
                    dockChoices[it].second()
                }
            }
            actions += tr("Compact icons on this page", "Упорядочить значки на странице",
                "Мураттаб кардани нишонаҳои саҳифа") to { compactPage() }
            actions += tr("Add a page", "Добавить страницу", "Иловаи саҳифа") to {
                if (pages < 20) { page = pages; pages++; Store.change("pages" to pages); render() }
            }
            actions += tr("Set as the default page", "Сделать главной страницей", "Саҳифаи асосӣ кардан") to {
                Store.change("defaultPage" to page); render()
            }
            if (pages > 1) actions += tr("Delete this page", "Удалить эту страницу", "Ҳазфи ин саҳифа") to { removePage() }
        }
        actions += (if (Store.runtime.getBoolean("temporaryLock", false)) tr("End temporary layout lock", "Снять временную блокировку", "Кушодани қулфи муваққатӣ")
            else tr("Lock the layout temporarily", "Временно заблокировать разметку", "Қулфи муваққатии тарҳ")) to {
            Store.runtime.edit().putBoolean("temporaryLock", !Store.runtime.getBoolean("temporaryLock", false)).apply()
            render()
        }
        choose(tr("Home actions", "Действия рабочего стола", "Амалҳои мизи корӣ"), actions.map { it.first }) { actions[it].second() }
    }

    private fun removePage() {
        val label = tr("Delete this page and its items?", "Удалить страницу и размещённые на ней элементы?", "Ин саҳифа ва унсурҳои онро ҳазф мекунед?")
        AlertDialog.Builder(this).setMessage(label).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (pages <= 1) return@setPositiveButton
                val rows = itemRows()
                val oldIcons = collectReferencedIconFiles(rows, tabs())
                rows.filter { !isDockItem(it) && it.optInt("page") == page && it.optString("kind") == "widget" }.forEach { widget ->
                    widget.optInt("widgetId", -1).takeIf { it != -1 }?.let { widgetId ->
                        widgetViews.remove(widgetId)
                        runCatching { host.deleteAppWidgetId(widgetId) }
                    }
                }
                val remaining = rows.filter { isDockItem(it) || it.optInt("page") != page }
                remaining.filter { !isDockItem(it) && it.optInt("page") > page }.forEach { it.put("page", it.optInt("page") - 1) }
                val default = defaultPage()
                pages--
                Store.writeLayout(remaining.jsonArray(), null, pages, defaultAfterDeletion(default, page, pages))
                val currentTabs = tabs()
                unpinRemovedShortcuts(rows, currentTabs, remaining, currentTabs)
                if (oldIcons.isNotEmpty() && !executor.isShutdown) {
                    executor.execute { ShortcutIcons.deleteUnused(applicationContext, oldIcons, remaining, currentTabs) }
                }
                page = page.coerceAtMost(pages - 1)
                render()
            }.show()
    }

    private fun location(item: JSONObject, target: Int, dock: Boolean) =
        item.optInt("page") == target && isDockItem(item) == dock

    private fun available(rows: List<JSONObject>, key: String, target: Int, dock: Boolean, cells: Int = 1): Boolean {
        val items = rows.filter { location(it, target, dock) }
        if (key.isNotEmpty() && items.any { it.optString("key") == key }) {
            val name = appName(key)
            feedback(if (dock) tr("$name is already in the dock", "$name уже в док-баре", "$name аллакай дар лавҳа аст")
                else tr("$name is already on this page", "$name уже находится на этой странице", "$name аллакай дар ин саҳифа аст"))
            return false
        }
        val capacity = if (dock) dockColumns() * dockRows()
            else homeColumns() * homeRows()
        val used = items.sumOf(::itemCells)
        if (used + cells <= capacity) return true
        feedback(if (dock) tr("Dock is full", "Док-бар заполнен", "Лавҳаи поён пур аст")
            else tr("This page is full", "На этой странице нет места", "Ин саҳифа пур аст"))
        return false
    }

    private fun homeColumns() = Store.int("homeColumns", 4).coerceIn(2, 7)

    private fun itemCells(item: JSONObject): Int = if (item.optString("kind") == "widget") {
        if (isDockItem(item)) item.optInt("width", 1).coerceIn(1, dockColumns()) * item.optInt("height", 1).coerceIn(1, dockRows())
        else item.optInt("width", 1).coerceIn(1, homeColumns()) * item.optInt("height", 1).coerceIn(1, minOf(5, homeRows()))
    } else 1

    private fun itemLabel(item: JSONObject) = if (item.optBoolean("builtInClock")) clockTitle() else item.optString("key").takeIf(String::isNotBlank)?.let(::appName)
        ?: item.optString("label").ifBlank { item.optString("name") }

    private fun placementFeedback(label: String, target: Int, dock: Boolean, moving: Boolean) {
        val displayPage = target + 1
        val text = when {
            dock && moving -> tr("$label moved to the dock", "$label перемещено в док-бар", "$label ба лавҳа кӯчонда шуд")
            dock -> tr("$label added to the dock", "$label добавлено в док-бар", "$label ба лавҳа илова шуд")
            moving -> tr("$label moved to home, page $displayPage", "$label перемещено на рабочий стол, страница $displayPage",
                "$label ба мизи корӣ, саҳифаи $displayPage кӯчонда шуд")
            else -> tr("$label added to home, page $displayPage", "$label добавлено на рабочий стол, страница $displayPage",
                "$label ба мизи корӣ, саҳифаи $displayPage илова шуд")
        }
        Diagnostics.event("Layout", "Placement: move=$moving dock=$dock page=$target", label)
        feedback(text)
    }

    private fun addItem(key: String, dock: Boolean = false, destination: Int = page): Boolean {
        if (locked()) return false
        val target = if (dock) dockPage else destination.coerceAtLeast(0)
        val all = itemRows()
        if (!available(all, key, target, dock)) return false
        val kind = shortcutKindForKey(key, dock)
        val item = JSONObject(importedTargets[key]?.toString() ?: "{}").apply {
            remove("row")
            remove("col")
            remove("dock")
            put("id", UUID.randomUUID().toString()).put("kind", kind).put("page", target).put("key", key)
        }
        saveItems(all + item)
        placementFeedback(appName(key), target, dock, moving = false)
        return true
    }

    private fun addToHome() {
        val choices = listOf(
            tr("Application", "Приложение", "Барнома") to { chooseApp { addItem(it) } },
            tr("Folder", "Папка", "Ҷузвдон") to { createFolder(false) },
            clockTitle() to { chooseClockRow() },
            tr("Widget", "Виджет", "Виҷет") to { chooseWidget() },
            tr("App shortcut", "Ярлык приложения", "Миёнабури барнома") to { chooseShortcutConfig() },
            tr("Launcher action", "Действие лаунчера", "Амали лаунчер") to {
                val actions = actionLabels().toList()
                choose(tr("Launcher action", "Действие лаунчера", "Амали лаунчер"),actions.map { it.second }) {
                    addItem("action:${actions[it].first}")
                }
            }
        )
        choose(tr("Add to home", "Добавить на рабочий стол", "Илова ба мизи корӣ"), choices.map { it.first }) { choices[it].second() }
    }

    /** Pins a dynamic or manifest shortcut of an installed app, like dragging it out on stock launchers. */
    private fun pinSystemShortcut(shortcut: ShortcutInfo) {
        if (locked()) {
            feedback(tr("Home screen layout is locked", "Разметка рабочего стола заблокирована", "Тарҳи мизи корӣ қулф аст"))
            return
        }
        placeShortcutInfo(shortcut) {
            runCatching {
                if (!appsApi.hasShortcutHostPermission()) return@runCatching false
                // pinShortcuts() replaces this launcher's pinned set for the package, so keep the existing ones.
                val pinnedQuery = LauncherApps.ShortcutQuery().setPackage(shortcut.`package`)
                    .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
                val ids = appsApi.getShortcuts(pinnedQuery, shortcut.userHandle).orEmpty().map { it.id }.toMutableSet()
                ids += shortcut.id
                appsApi.pinShortcuts(shortcut.`package`, ids.toList(), shortcut.userHandle)
                true
            }.onFailure { Diagnostics.failure("PinShortcut", it) }.getOrDefault(false)
        }
    }

    private fun placeShortcutInfo(shortcut: ShortcutInfo, accept: () -> Boolean) {
        val label = shortcutDisplayLabel(shortcut)
        val icon = runCatching { appsApi.getShortcutIconDrawable(shortcut, resources.displayMetrics.densityDpi) }.getOrNull()
            ?: runCatching { packageManager.getApplicationIcon(shortcut.`package`) }.getOrNull()
        val result = placePinnedShortcut(this, shortcut, label, icon, dp(64).coerceIn(64, 192), accept)
        announcePinPlacement(this, result, label)
    }

    /** Lists apps that offer shortcuts through ACTION_CREATE_SHORTCUT, such as direct dial or payment shortcuts. */
    private fun chooseShortcutConfig() {
        if (locked() || executor.isShutdown) return
        executor.execute {
            val entries = users.userProfiles.flatMap { profile ->
                runCatching { appsApi.getShortcutConfigActivityList(null, profile) }.getOrDefault(emptyList())
            }.map { info ->
                val app = runCatching { info.applicationInfo.loadLabel(packageManager).toString() }.getOrDefault(info.componentName.packageName)
                val label = runCatching { info.label.toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: app
                val profileName = if (info.user != Process.myUserHandle()) " (" + tr("Work", "Рабочий", "Корӣ") + ")" else ""
                info to (if (label.equals(app, ignoreCase = true)) label else "$app: $label") + profileName
            }.sortedBy { it.second.lowercase() }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (entries.isEmpty()) {
                    feedback(tr("No apps offer shortcuts", "Нет приложений с ярлыками", "Барномаҳои дорои миёнабур нестанд"))
                    return@runOnUiThread
                }
                choose(tr("App shortcut", "Ярлык приложения", "Миёнабури барнома"), entries.map { it.second }) {
                    startShortcutConfig(entries[it].first)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun startShortcutConfig(info: LauncherActivityInfo) {
        val sender = runCatching { appsApi.getShortcutConfigActivityIntent(info) }
            .onFailure { Diagnostics.failure("ShortcutConfig", it) }.getOrNull()
        val started = runCatching {
            if (sender != null) startIntentSenderForResult(sender, 93, null, 0, 0, 0)
            else startActivityForResult(Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(info.componentName), 93)
        }.onFailure { Diagnostics.failure("ShortcutConfig", it) }.isSuccess
        if (!started) message(tr("Could not open the shortcut screen", "Не удалось открыть экран ярлыка", "Экрани миёнабур кушода нашуд"))
    }

    private fun receiveShortcutConfig(data: Intent?) {
        if (data == null) return
        if (locked()) {
            feedback(tr("Home screen layout is locked", "Разметка рабочего стола заблокирована", "Тарҳи мизи корӣ қулф аст"))
            return
        }
        val request = runCatching { appsApi.getPinItemRequest(data) }.getOrNull()
        if (request != null) {
            val info = request.shortcutInfo
            if (request.requestType != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT || info == null || !request.isValid) {
                message(tr("Could not add the shortcut", "Не удалось добавить ярлык", "Илова кардани миёнабур муяссар нашуд"))
                return
            }
            placeShortcutInfo(info) {
                runCatching { request.accept() }.onFailure { Diagnostics.failure("ShortcutConfig", it) }.getOrDefault(false)
            }
            return
        }
        installLegacyShortcut(applicationContext, data)
    }

    private fun createFolder(drawer: Boolean, initial: List<String> = emptyList(), sources: Set<String> = emptySet(), targetPage: Int = page.coerceAtLeast(0)) {
        val label = tr("Folder name", "Название папки", "Номи ҷузвдон")
        titleField(label) { name ->
            val folder = JSONObject().put("id", UUID.randomUUID().toString()).put("kind", "folder")
                .put("page", targetPage).put("folder", true).put("name", name).put("members", JSONArray(initial))
            if (drawer) {
                Store.write("tabs", (tabs() + folder).jsonArray())
                drawerRefresh?.invoke()
                editMembers(folder) { saveGroup(it, true) }
            } else {
                preserveMemberTargets(folder, initial)
                val rows = itemRows()
                val anchor = rows.firstOrNull { it.optString("id") in sources }
                if (anchor != null) {
                    val grid = CellMap(rows.filter { location(it, targetPage, false) }, homeRows(), homeColumns())
                    grid.cell(anchor)?.let { folder.put("row", it.row).put("col", it.col) }
                }
                saveItems(rows.filterNot { it.optString("id") in sources } + folder)
                if (initial.isEmpty()) editMembers(folder) { saveGroup(it, false) }
                else feedback(tr("Folder $name created","Создана папка «$name»","Ҷузвдони «$name» сохта шуд") + ", " + pageLabel(folder.getInt("page")))
            }
        }
    }

    private fun saveGroup(group: JSONObject, drawer: Boolean) {
        if (drawer) {
            val previousTabs = tabs()
            val nextTabs = previousTabs.map { if (it.optString("id") == group.optString("id")) group else it }
            Store.write("tabs", nextTabs.jsonArray())
            val currentHome = itemRows()
            unpinRemovedShortcuts(currentHome, previousTabs, currentHome, nextTabs)
            drawerRefresh?.invoke()
        } else saveItems(itemRows().map { if (it.optString("id") == group.optString("id")) group else it })
        if (folderId == group.optString("id") && folderDrawer == drawer) {
            folderDialog?.takeIf { it.isShowing }?.let { displayFolder(it, group, drawer, folderKey) }
        }
    }

    private fun bottomCard(title: String, populate: (LinearLayout, Dialog) -> Unit) {
        val dialog = Dialog(this)
        val body = column().apply {
            setPadding(dp(16),dp(12),dp(16),dp(16))
            background = card(palette.background,22)
            heading(title)
        }
        populate(body,dialog)
        val content = ScrollView(this).apply {
            isFillViewport = false
            addView(body)
        }
        dialog.setContentView(content)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
        dialog.window?.let { it.setLayout(-1, -2); applyNavigationAppearance(it) }
        if (!screenReaderActive() && Store.int("animation",180) != 0) {
            body.translationY = dp(20).toFloat()
            body.alpha = .65f
            body.animate().translationY(0f).alpha(1f).setDuration(Store.int("animation",180).coerceIn(0,600).toLong()).start()
        }
    }

    private var folderDialog: Dialog? = null
    private var folderDrawer = false
    private var folderId: String? = null
    private var restoreFolder: String? = null
    private var folderKey: String? = null

    private fun focusFolder(dialog: Dialog, view: View) {
        if (screenReaderActive()) readerFocus.afterLayout(view) {
            view.takeIf { dialog.isShowing && folderDialog === dialog }
        } else view.post {
            if (dialog.isShowing && view.isAttachedToWindow) {
                view.isFocusableInTouchMode = true
                view.requestFocus()
            }
        }
    }

    private fun fullScreenDialog(): Dialog = Dialog(this, android.R.style.Theme_Material_NoActionBar).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setCancelable(true)
    }

    private fun openFolder(folder: JSONObject, drawer: Boolean, resumeKey: String? = null) {
        folderDialog?.dismiss()
        val dialog = fullScreenDialog()
        folderDialog = dialog
        dialog.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_BACK && selection?.member != null) {
                if (event.action == KeyEvent.ACTION_UP && !contentDrag) endSelection()
                true
            } else false
        }
        val source = if (drawer) drawerOrigin else homeOrigin
        val id = folder.optString("id")
        val identity = if (drawer) "folder:$id" else id
        folderOrigin = source?.copy(identity = identity) ?: Origin(page,dockPage,activeTab,identity,drawer,0,0)
        folderId = folder.optString("id")
        folderDrawer = drawer
        folderKey = resumeKey
        dialog.setOnDismissListener {
            if (folderDialog === dialog) {
                if (selection?.member != null) endSelection()
                folderContent = null
                folderDialog = null
                folderId = null
                folderKey = null
                val origin = folderOrigin
                folderOrigin = null
                if (!isDestroyed && !isFinishing && origin?.drawer == applications && activeDrawerDrag == null)
                    restoreFocus(origin)
            }
        }
        dialog.window?.apply {
            setFormat(android.graphics.PixelFormat.TRANSLUCENT)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            navigationBarColor = Color.BLACK
            statusBarColor = Color.BLACK
            if (Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false
            if (Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
        }
        displayFolder(dialog, folder, drawer, resumeKey)
    }

    private fun displayFolder(dialog: Dialog, folder: JSONObject, drawer: Boolean, resumeKey: String?) {
        val name = folder.optString("name").ifBlank { tr("Folder", "Папка", "Ҷузвдон") }
        val content = column().apply {
            setBackgroundColor(Color.BLACK)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(36), dp(24), dp(20))
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(dp(24) + bars.left, dp(36) + bars.top, dp(24) + bars.right, dp(20) + bars.bottom)
                insets
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { dialog.dismiss() }
        }
        folderContent = content
        val header = row()
        val options = folderActions(folder, drawer)
        fun menu() {
            if (options.isEmpty()) return
            folderMenu(folder, drawer)
        }
        val title = text(name, 29f, true).apply {
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            isFocusable = true
            if (options.isNotEmpty()) {
                setOnLongClickListener { menu(); true }
                customActions(this) { folderActions(folder, drawer) }
            }
        }
        header.addView(title, LinearLayout.LayoutParams(0,-2,1f))
        if (options.isNotEmpty()) header.addView(iconButton(android.R.drawable.ic_menu_more,
            tr("Folder actions", "Действия с папкой", "Амалҳои ҷузвдон"), Color.WHITE, ::menu), LinearLayout.LayoutParams(dp(48),dp(48)))
        content.addView(header)
        val body = column().apply {
            setPadding(0,dp(8),0,dp(16))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { dialog.dismiss() }
        }
        val columns = folder.optInt("folderColumns", 3).coerceIn(2,4)
        var initial: View = title
        members(folder).chunked(columns).forEach { items ->
            val line = row()
            items.forEach { key ->
                val icon = tile(key, member = FolderMember(folder.getString("id"), drawer)).apply {
                    minimumHeight = tileHeight() + dp(18)
                }
                if (key == resumeKey) initial = icon
                line.addView(icon, LinearLayout.LayoutParams(0,-2,1f))
            }
            repeat(columns - items.size) { line.addView(View(this), LinearLayout.LayoutParams(0,1,1f)) }
            body.addView(line)
        }
        content.addView(ScrollView(this).apply {
            addView(body)
        }, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(12) })
        // Android keeps drag localState in the window that started it. Keep the
        // full-screen dialog attached and route its screen coordinates to the grid.
        val hostView = FrameLayout(this).apply { addView(content, FrameLayout.LayoutParams(-1, -1)) }
        hostView.setOnDragListener { surface, event ->
            val source = event.localState as? DrawerDrag ?: return@setOnDragListener false
            val member = source.member ?: return@setOnDragListener false
            if (member.id != folder.optString("id") || source !== activeDrawerDrag) return@setOnDragListener false
            if (event.action == DragEvent.ACTION_DRAG_STARTED) {
                content.alpha = 0f
                dialog.setCancelable(false)
            }
            val accepted = handleDrawerDrag(hostView, event)
            if (event.action == DragEvent.ACTION_DRAG_STARTED && selection == null) showDropFolder(source, folder, drawer)
            if (event.action == DragEvent.ACTION_DRAG_ENDED) {
                val reordered = reorderedFolder
                reorderedFolder = null
                if (event.result && reordered == null) dialog.dismiss()
                else {
                    if (member.drawer && !applications) openDrawer(false)
                    content.alpha = 1f
                    dialog.setCancelable(true)
                    folderKey = source.key
                    if (selection == null) surface.post { if (dialog.isShowing) displayFolder(dialog, reordered ?: folder, drawer, source.key) }
                    if (!event.result && selection == null) feedback(tr("Move cancelled", "Перемещение отменено", "Интиқол бекор шуд"))
                }
            }
            accepted
        }
        readerFocus.observe(content)
        dialog.setContentView(hostView)
        if (!dialog.isShowing) dialog.show()
        dialog.window?.setLayout(-1,-1)
        content.requestApplyInsets()
        focusFolder(dialog, initial)
    }

    private data class MenuAction(val key: String, val label: String, val run: () -> Unit)

    private fun menuItem(key: String, run: () -> Unit) = MenuAction(key, menuLabel(key), run)

    private fun ordered(kind: MenuKind, options: List<MenuAction>) =
        kind.read().arrange(options) { it.key }.map { it.label to it.run }

    private fun folderActions(folder: JSONObject, drawer: Boolean, reader: Boolean = false): List<Pair<String, () -> Unit>> {
        if (selection != null) return emptyList()
        val navigation = if (reader) listOf(menuItem("openFolder") { openFolder(folder, drawer) }) else emptyList()
        if (!drawer && locked()) return ordered(MenuKind.FOLDER, navigation)
        val name = folder.optString("name")
        val options = mutableListOf(
            menuItem("members") {
                editMembers(folder) { updated ->
                    saveGroup(updated, drawer)
                    feedback(tr("Folder apps updated", "Приложения в папке обновлены", "Барномаҳои ҷузвдон нав шуданд"))
                }
            },
            menuItem("rename") {
                titleField(tr("Folder name", "Название папки", "Номи ҷузвдон"), name) { updated ->
                    saveGroup(JSONObject(folder.toString()).put("name", updated), drawer)
                    feedback(tr("Folder renamed to $updated", "Папка переименована в $updated", "Номи ҷузвдон ба $updated иваз шуд"))
                }
            }
        )
        options += menuItem("sort") {
            val collator = java.text.Collator.getInstance(language())
            val names = members(folder).sortedWith { first, second -> collator.compare(appName(first), appName(second)) }
            saveGroup(JSONObject(folder.toString()).put("members", JSONArray(names)), drawer)
        }
        if (!drawer) {
            if (isDockItem(folder)) {
                options += menuItem("toHome") {
                    folderDialog?.dismiss()
                    pickPage(folder)
                }
                val dockPageCount = dockPages()
                if (dockPageCount > 1) options += menuItem("dockPage") {
                    folderDialog?.dismiss()
                    choose(tr("Dock page", "Страница док-бара", "Саҳифаи лавҳа"),
                        (1..dockPageCount).map { tr("Page $it", "Страница $it", "Саҳифаи $it") },
                        folder.optInt("page")) { move(folder, it, true) }
                }
            } else {
                options += menuItem("moveFolder") {
                    folderDialog?.dismiss()
                    pickPage(folder)
                }
                if (Store.bool("dock", true)) options += menuItem("dock") {
                    folderDialog?.dismiss()
                    move(folder, dockPage, true)
                }
            }
            options += menuItem("cover") {
                saveGroup(JSONObject(folder.toString()).put("cover", !folder.optBoolean("cover")), false)
            }
        }
        options += menuItem("removeFolder") {
            folderDialog?.dismiss()
            if (drawer) {
                val previous = tabs()
                val oldIcons = collectReferencedIconFiles(layoutCache, previous)
                val nextTabs = previous.filterNot { it.optString("id") == folder.optString("id") }
                Store.write("tabs", nextTabs.jsonArray())
                val currentHome = itemRows()
                unpinRemovedShortcuts(currentHome, previous, currentHome, nextTabs)
                if (oldIcons.isNotEmpty() && !executor.isShutdown) {
                    executor.execute { ShortcutIcons.deleteUnused(applicationContext, oldIcons, currentHome, nextTabs) }
                }
                drawerRefresh?.invoke()
                feedback(tr("Folder removed", "Папка удалена", "Ҷузвдон ҳазф шуд"))
            } else removeItem(folder)
        }
        if (!locked()) options += menuItem("select") {
            if (folderDialog == null) openFolder(folder, drawer)
            beginSelection(false, FolderMember(folder.getString("id"), drawer))
        }
        options += navigation
        if (reader) options += menuItem("allFolderActions") { folderMenu(folder, drawer) }
        return ordered(MenuKind.FOLDER, options)
    }

    private fun folderMenu(folder: JSONObject, drawer: Boolean) {
        Diagnostics.event("Folder", "Open actions drawer=$drawer", folder.optString("name"))
        val options = folderActions(folder, drawer)
        if (options.isNotEmpty()) choose(folder.optString("name"), options.map { it.first }) { options[it].second() }
    }

    private fun folderTile(folder: JSONObject, drawer: Boolean = false): View = TileColumn().apply {
        setPadding(dp(2),dp(4),dp(2),dp(2))
        identity = if (drawer) "folder:${folder.optString("id")}" else folder.optString("id")
        val cover = folder.optBoolean("cover")
        val entries = members(folder)
        val first = entries.firstOrNull()
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        val size = dp(Store.int("iconSize",54).coerceIn(36,68))
        val icon = FrameLayout(this@HomeActivity).apply { clipChildren = false }
        if (cover && first != null) {
            val coverImage = ImageView(this@HomeActivity).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            loadInto(coverImage, first)
            icon.addView(coverImage, FrameLayout.LayoutParams(-1,-1))
        } else {
            val side = previewSide(entries.size,Store.int("iconSize",54))
            val shape = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xff202632.toInt())
                setStroke(dp(1), 0x77ffffff)
            }
            val grid = column().apply {
                background = shape
                clipToOutline = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            fun roundGrid(diameter: Int) {
                val rounding = Store.int("folderCorner",36).coerceIn(0,36) / 36f
                shape.cornerRadius = diameter * rounding / 2f
                val inset = (diameter * (.06f + .085f * rounding)).toInt()
                grid.setPadding(inset,inset,inset,inset)
                grid.invalidateOutline()
            }
            grid.addOnLayoutChangeListener { _,l,t,r,b,_,_,_,_ -> roundGrid(minOf(r-l,b-t)) }
            refreshFolder = { roundGrid(minOf(grid.width,grid.height)) }
            repeat(side) { r ->
                val line = row()
                repeat(side) { c ->
                    val mini = ImageView(this@HomeActivity).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(1,1,1,1)
                    }
                    entries.getOrNull(r * side + c)?.let { loadInto(mini,it) }
                    line.addView(mini, LinearLayout.LayoutParams(0,-1,1f))
                }
                grid.addView(line, LinearLayout.LayoutParams(-1,0,1f))
            }
            icon.addView(grid, FrameLayout.LayoutParams(-1,-1))
        }
        addView(icon, LinearLayout.LayoutParams(size, size))
        val inDock = !drawer && isDockItem(folder)
        addView(text(folder.optString("name"),Store.int("labelSize",13).coerceIn(10,22).toFloat()).apply {
            visibility = if (Store.bool("folderTitles",true) && (!inDock || Store.bool("dockLabels"))) View.VISIBLE else View.GONE
            setPadding(0,dp(2),0,0)
            typeface = labelTypeface()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            gravity = Gravity.CENTER
            maxLines = Store.int("labelLines",1).coerceIn(1,2)
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (!drawer && Store.bool("wallpaper",true)) { setTextColor(Color.WHITE); setShadowLayer(2f,0f,1f,Color.BLACK) }
        },LinearLayout.LayoutParams(-1,-2))
        val label = tr("Folder","Папка","Ҷузвдон") + " " + folder.optString("name") +
            if (cover) ", " + tr("cover mode","режим обложки","ҳолати ҷилд") else ""
        bindBadge(this, icon, label, entries, folder = true)
        refreshLabel = {
            (getChildAt(1) as? TextView)?.let { title ->
                title.visibility = if (Store.bool("folderTitles",true) && (!inDock || Store.bool("dockLabels"))) View.VISIBLE else View.GONE
                title.typeface = labelTypeface()
                title.textSize = Store.int("labelSize",13).coerceIn(10,22).toFloat()
                title.maxLines = Store.int("labelLines",1).coerceIn(1,2)
            }
        }
        setOnClickListener {
            if (selection == null) {
                if (cover && first != null) targetApp(first) else openFolder(folder,drawer)
            }
        }
        setOnLongClickListener {
            if (selection == null) {
                if (cover) openFolder(folder,drawer) else folderMenu(folder,drawer)
            }
            true
        }
        customActions(this) { folderActions(folder, drawer, reader = true) }
        if (!drawer && !locked()) installDragSource(this, DrawerDrag("",folder.optString("id")))
    }

    private fun drawerMenu() {
        if (selection != null) return
        val createTab = tr("Create tab", "Создать вкладку", "Сохтани варақа")
        val options = mutableListOf(
            createTab to { titleField(createTab) { title ->
                val tab = JSONObject().put("id", UUID.randomUUID().toString()).put("name", title).put("members", JSONArray())
                Store.write("tabs", (tabs() + tab).jsonArray())
                activeTab = tab.optString("id")
                drawerRefresh?.invoke()
                editMembers(tab) { saveGroup(it, true) }
            } },
            tr("Create drawer folder", "Создать папку в меню", "Сохтани ҷузвдон дар рӯйхат") to { createFolder(true) },
            tr("App drawer settings", "Настройки меню приложений", "Танзими рӯйхати барномаҳо") to { settings("drawer") }
        )
        if (!locked()) options += menuLabel("select") to { beginSelection(true) }
        val tab = tabs().firstOrNull { it.optString("id") == activeTab }
        if (tab != null) {
            options += tr("Edit tab apps", "Выбрать приложения вкладки", "Интихоби барномаҳои варақа") to { editMembers(tab) { saveGroup(it, true) } }
            options += tr("Rename tab", "Переименовать вкладку", "Иваз кардани номи варақа") to {
                titleField(tr("Tab name", "Название вкладки", "Номи варақа"), tab.optString("name")) {
                    tab.put("name", it); saveGroup(tab, true)
                }
            }
            options += tr("Delete tab", "Удалить вкладку", "Ҳазфи варақа") to {
                val previousTabs = tabs()
                val nextTabs = previousTabs.filterNot { it.optString("id") == activeTab }
                Store.write("tabs", nextTabs.jsonArray())
                val currentHome = itemRows()
                unpinRemovedShortcuts(currentHome, previousTabs, currentHome, nextTabs)
                activeTab = ""; drawerRefresh?.invoke()
            }
        }
        choose(tr("App drawer options", "Настройки меню приложений", "Танзими рӯйхати барномаҳо"), options.map { it.first }) { options[it].second() }
    }

    private fun chooseHomeFolder(key: String) {
        val folders = itemRows().filter { it.optString("kind") == "folder" }.sortedBy { it.optInt("page") }
        val titles = folders.map { it.optString("name") + ", " + pageLabel(it.optInt("page")) }
        choose(tr("Add to folder","Добавить в папку","Илова ба ҷузвдон"),
            listOf(tr("New folder","Новая папка","Ҷузвдони нав")) + titles) { index ->
            if (index == 0) {
                val free = (listOf(page.coerceAtLeast(0)) + (0 until pages)).firstOrNull { at ->
                    CellMap(layoutCache.filter { location(it,at,false) },homeRows(),homeColumns()).vacancy() != null
                }
                if (free != null) createFolder(false,listOf(key),targetPage = free)
                else feedback(tr("No free cell","Нет свободной ячейки","Хонаи холӣ нест"))
            } else {
                val folder = folders[index-1]
                val at = folder.optInt("page")
                val cell = CellMap(layoutCache.filter { location(it,at,false) },homeRows(),homeColumns()).cell(folder) ?: return@choose
                if (focusMode()) chooseFolderPosition(DrawerDrag(key), folder)
                else place(DrawerDrag(key),DrawerDropZone(at,false,folder,cell))
            }
        }
    }

    private fun removeMember(member: FolderMember, key: String) {
        if (locked()) return
        val name = appName(key)
        val rows = (if (member.drawer) tabs() else itemRows()).toMutableList()
        if (!member.detach(rows, key)) return
        if (member.drawer) {
            Store.write("tabs", rows.jsonArray())
            drawerRefresh?.invoke()
        } else saveItems(rows)
        val folder = rows.firstOrNull { it.optString("id") == member.id }
        if (folder == null) folderDialog?.dismiss()
        else folderDialog?.let { displayFolder(it, folder, member.drawer, members(folder).firstOrNull()) }
        handler.post { feedback(tr("$name removed from folder", "«$name» убрано из папки", "«$name» аз ҷузвдон бардошта шуд")) }
    }

    private fun moveMemberToHome(member: FolderMember, key: String, target: Int) {
        if (locked()) return
        if (focusMode() && target < pages) {
            page = target
            startChoosing(key, null, member)
            return
        }
        val grid = CellMap(layoutCache.filter { location(it, target, false) }, homeRows(), homeColumns())
        val free = grid.vacancy()
        if (free == null) {
            feedback(tr("No free cell", "Нет свободной ячейки", "Хонаи холӣ нест"))
            return
        }
        if (place(DrawerDrag(key, member = member), DrawerDropZone(target, false, null, free))) {
            folderDialog?.dismiss()
            if (applications) showHome(false)
        }
    }

    private fun placementActions(key: String, item: JSONObject?, member: FolderMember?): List<MenuAction> {
        if (locked()) return emptyList()
        if (member != null) return listOf(
            menuItem("within") {
                val group = (if (member.drawer) tabs() else itemRows()).firstOrNull { it.optString("id") == member.id }
                if (group != null) chooseFolderPosition(DrawerDrag(key, member = member), group, member.drawer)
            },
            menuItem("removeMember") { removeMember(member, key) },
            menuItem("extract") {
                chooseHomePage(menuLabel("extract"), page) { moveMemberToHome(member, key, it) }
            }
        )
        if (item == null) return listOf(
            menuItem("place") {
                chooseHomePage(tr("Add to page…", "Добавить на страницу…", "Илова ба саҳифа…"), page) { target ->
                    if (focusMode() && target < pages) {
                        page = target
                        startChoosing(key, null)
                    } else if (addItem(key, destination = target) && applications) showHome(false)
                }
            },
            menuItem("addFolder") { chooseHomeFolder(key) },
            menuItem("addDock") { addItem(key, true); Unit }
        )
        val options = mutableListOf(
            menuItem("previous") { shiftItem(item, -1) },
            menuItem("next") { shiftItem(item, 1) }
        )
        if (focusMode()) options.add(0, menuItem("move") { startChoosing(key,item) })
        if (isDockItem(item)) {
            options += menuItem("toHome") { pickPage(item) }
            val count = dockPages()
            if (count > 1) options += menuItem("dockPage") {
                choose(tr("Dock page", "Страница док-бара", "Саҳифаи лавҳа"), (1..count).map { tr("Page $it", "Страница $it", "Саҳифаи $it") },
                    item.optInt("page")) { move(item, it, true) }
            }
        } else {
            options += menuItem("page") { pickPage(item) }
            options += menuItem("dock") { move(item, dockPage, true); Unit }
            options += menuItem("putFolder") {
                val folders = itemRows().filter { it.optString("kind") == "folder" && it.optInt("page") == item.optInt("page") }
                choose(tr("Put in a folder", "Поместить в папку", "Гузоштан ба ҷузвдон"),
                    listOf(tr("New folder", "Новая папка", "Ҷузвдони нав")) + folders.map { it.optString("name") }) { index ->
                    if (index == 0) createFolder(false, listOf(key), setOf(item.optString("id")))
                    else if (focusMode()) chooseFolderPosition(DrawerDrag(key, item.getString("id")), folders[index - 1])
                    else addToFolder(item, folders[index - 1])
                }
            }
        }
        options += menuItem("remove") { removeItem(item) }
        return options
    }

    private fun appActions(app: App?): List<MenuAction> {
        if (app == null) return emptyList()
        val name = app.info.componentName.packageName
        val playUrl = "https://play.google.com/store/apps/details?id=${Uri.encode(name)}"
        val result = mutableListOf<MenuAction>()
        result += menuItem("info") { openAppInfo(app) }
        result += menuItem("play") {
            Diagnostics.event("Play", "Open listing", name)
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${Uri.encode(name)}")).setPackage("com.android.vending")
            try { startActivity(intent) } catch (failure: Exception) {
                Diagnostics.failure("Play", failure)
                openSystem(Intent(Intent.ACTION_VIEW, Uri.parse(playUrl)))
            }
        }
        result += menuItem("copyPlay") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Google Play", playUrl))
            feedback(tr("Link copied", "Ссылка скопирована", "Пайванд нусхабардорӣ шуд"))
        }
        result += menuItem("sharePlay") {
            Diagnostics.event("Play", "Share listing", name)
            shareText(playUrl)
        }
        result += menuItem("shareApk") { exportApp(app, true) }
        result += menuItem("saveApk") { exportApp(app, false) }
        if ((app.info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0) {
            result += menuItem("uninstall") {
                val user = app.info.user
                uninstallChecks.begin(name to user)
                val delete = Intent(Intent.ACTION_DELETE, Uri.parse("package:$name")).putExtra(Intent.EXTRA_USER, user)
                if (!openSystem(delete)) uninstallChecks.clear()
                Unit
            }
        }
        return result
    }

    private fun exportApp(app: App, share: Boolean) {
        val info = app.info.applicationInfo
        val base = info.publicSourceDir ?: info.sourceDir
        val mime = "application/vnd.android.package-archive"
        val version = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(info.packageName, 0).versionName
        }.onFailure { Diagnostics.failure("APK", it) }.getOrNull() ?: runCatching {
            @Suppress("DEPRECATION")
            base?.let { packageManager.getPackageArchiveInfo(it, 0)?.versionName }
        }.onFailure { Diagnostics.failure("APK", it) }.getOrNull() ?: "unknown"
        val filename = safeExportName("${appName(app.key)}_$version") + ".apk"
        val input = { File(requireNotNull(base)).inputStream() }
        Diagnostics.event("APK", "Export: shared=$share split=${!info.splitSourceDirs.isNullOrEmpty()}", info.packageName)
        val send = {
            if (share) shareFile(filename, mime, "shared_apks", input)
            else exportDownload(filename, mime, input)
        }
        if (info.splitSourceDirs.isNullOrEmpty()) send()
        else AlertDialog.Builder(this)
            .setMessage(tr("This app uses split APKs. Only the base APK will be exported.",
                "Приложение состоит из нескольких APK. Будет экспортирован только базовый APK.",
                "Барнома аз якчанд APK иборат аст. Танҳо APK-и асосӣ содир мешавад."))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> send() }.show()
    }

    private fun appOptions(key: String, item: JSONObject?, member: FolderMember?, reader: Boolean = false): List<Pair<String, () -> Unit>> {
        if (selection != null) return emptyList()
        val drawer = item == null && member == null
        val app = importedApp(key) ?: appIndex[key]
        val order = (if (drawer) MenuKind.DRAWER else MenuKind.HOME).read()
        val choices = placementActions(key, item, member).toMutableList()
        if (!locked()) choices += menuItem("select") { beginSelection(drawer, member, DrawerDrag(key, item?.optString("id"), member)) }
        if (key.startsWith("web:") || key.startsWith("pin:") || key.startsWith("legacy:")) choices += menuItem("edit") {
            editAppCard(key)
        }
        if (key.startsWith("pin:")) {
            val meta = importedTargets[key]
            val parsed = parsePinKey(key)
            val pkg = meta?.optString("packageName").orEmpty().ifBlank { parsed?.packageName.orEmpty() }
            val serial = if (meta?.has("userSerial") == true) meta.optLong("userSerial", -1L) else (parsed?.userSerial ?: -1L)
            if (pkg.isNotBlank() && serial >= 0L) {
                val user = users.getUserForSerialNumber(serial) ?: Process.myUserHandle()
                choices += menuItem("info") { openPackageInfo(pkg, user) }
            }
        }
        if (app != null) {
            val name = app.info.applicationInfo.packageName
            val user = app.info.user
            if ("shortcuts" !in order.hidden && !Store.bool("lock_${app.key}") && appsApi.hasShortcutHostPermission()) {
                val query = LauncherApps.ShortcutQuery().setPackage(name)
                    .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
                val systemShortcuts = runCatching { appsApi.getShortcuts(query, user) }.getOrNull().orEmpty().filter { it.isEnabled }
                    .distinctBy { it.id }
                systemShortcuts.forEach { shortcut ->
                    choices += MenuAction("shortcuts", shortcutDisplayLabel(shortcut)) { runCatching { appsApi.startShortcut(shortcut, null, null) }; Unit }
                }
                if (systemShortcuts.isNotEmpty() && !locked()) {
                    val title = tr("Add app shortcut to home", "Добавить системный ярлык на рабочий стол", "Илова кардани миёнабури система ба мизи корӣ")
                    choices += MenuAction("shortcuts", title) {
                        if (systemShortcuts.size == 1) pinSystemShortcut(systemShortcuts.first())
                        else choose(title, systemShortcuts.map(::shortcutDisplayLabel)) { pinSystemShortcut(systemShortcuts[it]) }
                    }
                }
            }
            LauncherNotifications.badges[name to user]?.takeIf { Store.bool("badges") && !Store.bool("lock_${app.key}") && it.messages.isNotEmpty() }?.let { badge ->
                choices += menuItem("previews") {
                    val previews = badge.messages
                    AlertDialog.Builder(this).setTitle(appName(key))
                        .setItems(previews.map { it.text }.toTypedArray()) { _, index ->
                            openNotification(key, previews[index])
                        }
                        .setPositiveButton(android.R.string.ok, null).show()
                }
            }
            choices += menuItem("edit") { editAppCard(app.key) }
            choices += MenuAction("hide", if (Store.bool("hide_${app.key}")) tr("Show app", "Показать приложение", "Намоиши барнома")
                else tr("Hide app", "Скрыть приложение", "Пинҳон кардани барнома")) {
                Store.change("hide_${app.key}" to !Store.bool("hide_${app.key}")); render()
            }
            choices += MenuAction("lock", if (Store.bool("lock_${app.key}")) tr("Remove launcher lock", "Снять блокировку в лаунчере", "Кушодани қулфи лаунчер")
                else tr("Lock in launcher", "Заблокировать в лаунчере", "Қулф кардан дар лаунчер")) {
                authenticate(app.key) {
                    Store.change("lock_${app.key}" to !Store.bool("lock_${app.key}"))
                    unlockUntil.remove(app.key)
                    render()
                }
            }
            choices += appActions(app)
        }
        if (reader) {
            if (drawer && drawerSearch?.text.isNullOrBlank()) {
                choices += menuItem("previousLetter") { jumpSection?.invoke(key, -1) }
                choices += menuItem("nextLetter") { jumpSection?.invoke(key, 1) }
            }
            choices += menuItem("allActions") { appMenu(key, item, member) }
        }
        return order.arrange(choices) { it.key }.map { it.label to it.run }
    }

    private fun appMenu(key: String, item: JSONObject?, member: FolderMember?) {
        Diagnostics.event("Home", "Open app actions", key)
        val choices = appOptions(key, item, member)
        if (choices.isNotEmpty()) choose(appName(key), choices.map { it.first }) { choices[it].second() }
    }

    private fun refreshAppPresentation(key: String, labelOnly: Boolean = false) {
        if (labelOnly) {
            badgeTargets.keys.toList().filterIsInstance<TileColumn>().filter { it.tag == key }
                .forEach { it.refreshLabel?.invoke() }
            drawerRefresh?.invoke()
            return
        }
        invalidateIcon(key)
        if (key.startsWith("web:") || key.startsWith("pin:") || key.startsWith("legacy:")) {
            val id = folderId
            val drawer = folderDrawer
            folderDialog?.dismiss()
            (if (drawer) tabs() else layoutCache).firstOrNull { it.optString("id") == id }
                ?.let { openFolder(it, drawer, key) }
        }
        homePages?.updatePresentation()
        rebuildDock()
        drawerRefresh?.invoke()
    }

    private fun editAppCard(key: String) {
        bottomCard(tr("Edit icon and name","Изменить значок и имя","Таҳрири нишона ва ном")) { body, dialog ->
            val icon = ImageView(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            loadInto(icon,key)
            body.addView(icon,LinearLayout.LayoutParams(dp(56),dp(56)))
            val label = input(tr("App name","Имя приложения","Номи барнома"),appName(key))
            body.addView(label)
            body.button(tr("Save name","Сохранить имя","Сабти ном")) {
                val updated = label.text.toString().trim().take(100)
                if (updated.isEmpty()) label.error = tr("Enter a name","Введите название","Номро ворид кунед")
                else {
                    Store.change("label_$key" to updated)
                    dialog.dismiss()
                    refreshAppPresentation(key, labelOnly = true)
                }
            }
            body.button(tr("Choose a new icon","Выбрать новый значок","Интихоби нишонаи нав")) {
                iconTarget = key
                dialog.dismiss()
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                @Suppress("DEPRECATION")
                startActivityForResult(intent,92)
            }
            body.button(tr("Restore the original icon","Вернуть исходный значок","Барқарории нишонаи аслӣ")) {
                Store.change("icon_$key" to "original")
                dialog.dismiss()
                refreshAppPresentation(key)
            }
            body.button(tr("Restore the original name","Вернуть исходное имя","Барқарории номи аслӣ")) {
                Store.change("label_$key" to null)
                dialog.dismiss()
                refreshAppPresentation(key, labelOnly = true)
            }
        }
    }

    private fun openAppInfo(app: App) {
        openPackageInfo(app.info.componentName.packageName, app.info.user, app.info.componentName)
    }

    private fun openPackageInfo(packageName: String, user: UserHandle, component: ComponentName? = null) {
        val target = component ?: runCatching { appsApi.getActivityList(packageName, user)?.firstOrNull()?.componentName }.getOrNull()
        if (target != null && runCatching { appsApi.startAppDetailsActivity(target, user, null, null) }.isSuccess) return
        openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun chooseHomePage(title: String, current: Int, action: (Int) -> Unit) {
        val options = (0 until pages).map(::pageLabel).toMutableList()
        if (pages < 20) options.add(tr("New page", "Новая страница", "Саҳифаи нав"))
        val revision = Store.homeRevision
        choose(title, options, current) { index ->
            if (revision == Store.homeRevision && index <= pages) action(index)
            else feedback(tr("Layout changed. Try again", "Разметка изменилась. Повторите попытку", "Тарҳ тағйир ёфт. Бори дигар кӯшиш кунед"))
        }
    }

    private fun pickPage(item: JSONObject) {
        chooseHomePage(tr("Move to a page", "Переместить на страницу", "Кӯчондан ба саҳифа"),
            if (isDockItem(item)) -1 else item.optInt("page")) { move(item, it) }
    }

    private fun move(item: JSONObject, target: Int, dock: Boolean = false, before: String? = null): Boolean {
        val limit = if (dock) dockPages() else minOf(20, pages + 1)
        if (locked() || target !in 0 until limit) return false
        val all = itemRows()
        val id = item.optString("id")
        val source = all.firstOrNull { it.optString("id") == id } ?: return false
        val key = source.optString("key")
        val isFolder = source.optString("kind") == "folder"
        val same = location(source, target, dock)
        if (same && before == null) {
            feedback(tr("Already on this page", "Уже на этой странице", "Аллакай дар ин саҳифа аст"))
            return false
        }
        if (dock && key.isBlank() && !isFolder) {
            feedback(tr("Only shortcuts and folders fit in the dock", "В док-бар можно перемещать только ярлыки и папки", "Танҳо миёнабурҳо ва ҷузвдонҳоро ба лавҳа кӯчондан мумкин аст"))
            return false
        }
        if (same) {
            val from = all.indexOf(source)
            val to = all.indexOfFirst { it.optString("id") == before && location(it, target, dock) }
            if (to < 0 || from == to) return false
            val reordered = all.toMutableList()
            val fromItem = JSONObject(all[from].toString())
            val toItem = JSONObject(all[to].toString())
            for (coordinate in listOf("row", "col")) {
                fromItem.put(coordinate, all[to].opt(coordinate))
                toItem.put(coordinate, all[from].opt(coordinate))
            }
            reordered[from] = toItem
            reordered[to] = fromItem
            saveItems(reordered)
            feedback(tr("Position updated", "Позиция изменена", "Ҷой иваз шуд"))
            return true
        }
        val rows = all.filterNot { it.optString("id") == id }.toMutableList()
        if (!available(rows, key, target, dock, itemCells(source))) return false
        val targetKind = when {
            isFolder -> "folder"
            dock -> "dock"
            !isDockItem(source) -> source.optString("kind")
            else -> shortcutKindForKey(key, false)
        }
        val updated = JSONObject(source.toString()).put("page", target).put("kind", targetKind).apply {
            remove("row")
            remove("col")
            if (dock && isFolder) put("dock", true) else remove("dock")
        }
        val place = rows.indexOfFirst { before != null && it.optString("id") == before }
        rows.add(if (place < 0) rows.size else place, updated)
        saveItems(rows)
        placementFeedback(itemLabel(source), updated.getInt("page"), dock, moving = true)
        return true
    }

    private fun removeItem(item: JSONObject) {
        if (locked()) return
        if (item.optString("kind") == "widget" && item.has("widgetId")) {
            val widgetId = item.optInt("widgetId")
            widgetViews.remove(widgetId)
            runCatching { host.deleteAppWidgetId(widgetId) }.onFailure { Diagnostics.failure("Widget", it) }
        }
        saveItems(itemRows().filterNot { it.optString("id") == item.optString("id") })
        Diagnostics.event("Layout", "Removed ${item.optString("kind")}", itemLabel(item))
        feedback(when (item.optString("kind")) {
            "widget" -> tr("Widget removed", "Виджет убран", "Виҷет ҳазф шуд")
            "folder" -> tr("Folder removed", "Папка удалена", "Ҷузвдон ҳазф шуд")
            else -> tr("Shortcut removed", "Ярлык убран", "Миёнабур ҳазф шуд")
        })
    }

    private fun shiftItem(item: JSONObject, direction: Int) {
        if (locked()) return
        val rows = itemRows()
        val at = item.optInt("page")
        val dock = isDockItem(item)
        val grid = CellMap(rows.filter { location(it, at, dock) },
            if (dock) dockRows() else homeRows(), if (dock) dockColumns() else homeColumns())
        val to = grid.shift(item, direction)
        if (to == null) {
            feedback(tr("No position in this direction", "В этом направлении нет позиции", "Дар ин самт ҷой нест"))
            return
        }
        saveItems(rows, fillVacancies = false)
        Diagnostics.event("Layout", "Reordered direction=$direction", itemLabel(item))
        feedback(coordinates(DrawerDropZone(at, dock, cell = to)))
    }

    private inner class GroupSelection(val drawer: Boolean, val member: FolderMember?) {
        val items = linkedSetOf<DrawerDrag>()
        val bar = column().apply {
            setBackgroundColor(palette.surface)
            setPadding(dp(8), 0, dp(8), 0)
        }
        val count = text("", 17f, true)
        val buttons = row()
        fun accepts(source: DrawerDrag) = source.key.isNotEmpty() && source.member == member &&
            (member != null || drawer == (source.id == null))
    }

    private var selection: GroupSelection? = null
    private var folderContent: LinearLayout? = null
    private var drawerContent: LinearLayout? = null

    private fun beginSelection(drawer: Boolean, member: FolderMember? = null, first: DrawerDrag? = null) {
        if (locked() || selection != null || choosing != null) return
        val host = (if (member != null) folderContent else if (drawer) drawerContent else homeLayer) ?: return
        val group = GroupSelection(drawer, member)
        selection = group
        val heading = row()
        heading.addView(group.count, LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(compactButton(tr("Cancel", "Отмена", "Бекор кардан")) { endSelection() })
        group.bar.addView(heading)
        fun action(label: String, block: () -> Unit) {
            group.buttons.addView(compactButton(label) {
                if (selection === group && group.items.isNotEmpty() && !locked()) block()
            }.apply { setPadding(dp(12), 0, dp(12), 0) })
        }
        if (member != null) {
            action(menuLabel("extract")) {
                chooseHomePage(menuLabel("extract"), page) { commitGroup(GroupTarget.Page(it)) }
            }
            action(menuLabel("removeMember")) { commitGroup(GroupTarget.Remove) }
        } else {
            val toPage = if (drawer) tr("Add to page…", "Добавить на страницу…", "Илова ба саҳифа…")
                else tr("Move to page…", "Переместить на страницу…", "Кӯчондан ба саҳифа…")
            action(toPage) {
                chooseHomePage(toPage, page) { commitGroup(GroupTarget.Page(it)) }
            }
            action(menuLabel(if (drawer) "addFolder" else "putFolder") + "…") { groupFolderMenu(group) }
            if (drawer) action(tr("Hide selected", "Скрыть выбранные", "Пинҳон кардани интихобшудаҳо")) {
                val n = group.items.size
                Store.change(*group.items.map { "hide_${it.key}" to true }.toTypedArray())
                endSelection()
                drawerRefresh?.invoke()
                feedback(tr("Hidden: $n", "Скрыто: $n", "Пинҳон шуд: $n"))
            } else action(tr("Remove shortcuts", "Убрать ярлыки", "Ҳазфи миёнабурҳо")) {
                commitGroup(GroupTarget.Remove)
            }
        }
        group.bar.addView(HorizontalScrollView(this).apply { addView(group.buttons) })
        host.addView(group.bar, 0, LinearLayout.LayoutParams(-1, -2))
        if (first != null) toggleSelection(first) else updateSelection()
    }

    private fun groupFolderMenu(group: GroupSelection) {
        val folders = itemRows().filter { it.optString("kind") == "folder" }.sortedBy { it.optInt("page") }
        val create = tr("New folder", "Новая папка", "Ҷузвдони нав")
        choose(menuLabel(if (group.drawer) "addFolder" else "putFolder"),
            listOf(create) + folders.map { it.optString("name") + ", " + pageLabel(it.optInt("page")) }) { index ->
            if (index == 0) {
                titleField(tr("Folder name", "Название папки", "Номи ҷузвдон")) { name ->
                    commitGroup(GroupTarget.Create(name, page))
                }
            } else {
                val drop = folderDrop(group.items.first(), folders[index - 1], false)
                commitGroup(GroupTarget.Folder(drop, drop.remaining.size))
            }
        }
    }

    private fun endSelection() {
        val group = selection ?: return
        selection = null
        (group.bar.parent as? ViewGroup)?.removeView(group.bar)
        updateSelection()
    }

    private fun toggleSelection(source: DrawerDrag) {
        val group = selection ?: return
        if (!group.accepts(source) || contentDrag) return
        val marked = group.items.add(source)
        if (!marked) group.items.remove(source)
        updateSelection()
        val state = if (marked) tr("selected", "отмечено", "қайд шуд")
            else tr("deselected", "отметка снята", "қайд бардошта шуд")
        group.bar.announceForAccessibility("${appName(source.key)}, $state. ${group.count.text}")
    }

    private fun updateSelection() {
        selection?.let { group ->
            val n = group.items.size
            group.count.text = tr("Selected: $n", "Выбрано: $n", "Интихоб шуд: $n")
            for (i in 0 until group.buttons.childCount) group.buttons.getChildAt(i).isEnabled = n > 0
            group.bar.visibility = if (contentDrag) View.GONE else View.VISIBLE
        }
        badgeTargets.keys.toList().filterIsInstance<TileColumn>().forEach { it.syncSelection() }
    }

    private fun commitGroup(target: GroupTarget): Boolean {
        val group = selection ?: return false
        if (locked() || group.items.isEmpty()) return false
        val edit = GroupEdit(itemRows(), tabs(), homeRows(), homeColumns(), dockRows(), dockColumns(), pages)
        val error = edit.apply(group.items.toList(), target)
        if (error != null) {
            feedback(when (error) {
                GroupError.FULL -> tr("Not enough free cells. Nothing moved.", "Недостаточно свободных ячеек. Ничего не перемещено.",
                    "Хонаҳои холӣ намерасанд. Ҳеҷ чиз кӯчонда нашуд.")
                GroupError.DUPLICATE -> tr("Duplicate shortcut. Nothing changed.", "Повтор ярлыка. Изменений нет.",
                    "Миёнабур такрор мешавад. Ҳеҷ чиз тағйир наёфт.")
                GroupError.CHANGED -> tr("Layout changed. Try again", "Разметка изменилась. Повторите попытку",
                    "Тарҳ тағйир ёфт. Бори дигар кӯшиш кунед")
            })
            return false
        }
        // Preserve exact destinations when extracting the last members of a folder.
        val preserve = (target as? GroupTarget.Page)?.takeIf { !it.dock && group.member != null }?.page
        val groups = edit.groups.takeIf { group.member?.drawer == true }
        val change = saveItems(edit.home, groups = groups, preservePage = preserve)
        if (groups != null) drawerRefresh?.invoke()
        val n = group.items.size
        val result = when (target) {
            GroupTarget.Remove -> if (group.member != null) tr("Removed from folder: $n", "Убрано из папки: $n", "Аз ҷузвдон бардошта шуд: $n")
                else tr("Shortcuts removed: $n", "Убрано ярлыков: $n", "Миёнабурҳо ҳазф шуданд: $n")
            is GroupTarget.Page -> {
                val at = if (target.dock) tr("Dock", "Док-бар", "Лавҳаи поён") else pageLabel(change.index(target.page))
                tr("Placed: $n. $at", "Размещено: $n. $at", "Ҷойгир шуд: $n. $at")
            }
            is GroupTarget.Folder -> {
                val title = target.drop.title
                val pos = target.position + 1
                tr("Folder “$title”, inserted: $n, position $pos", "Папка «$title», добавлено: $n, позиция $pos",
                    "Ҷузвдони «$title», илова шуд: $n, ҷойи $pos")
            }
            is GroupTarget.Create -> {
                val name = target.name
                val at = pageLabel(edit.home.last().getInt("page"))
                tr("Created folder “$name”. Added: $n. $at", "Создана папка «$name». Добавлено: $n. $at",
                    "Ҷузвдони «$name» сохта шуд. Илова шуд: $n. $at")
            }
        }
        endSelection()
        if (group.member != null && activeDrawerDrag == null) {
            folderDialog?.dismiss()
        }
        if (target is GroupTarget.Page && applications && activeDrawerDrag == null) showHome(false)
        handler.post { feedback(result) }
        return true
    }

    private fun placeGroup(source: DrawerDrag, zone: DrawerDropZone): Boolean {
        val group = selection ?: return false
        if (homeRevision != Store.homeRevision) {
            feedback(tr("Layout changed. Try again", "Разметка изменилась. Повторите попытку", "Тарҳ тағйир ёфт. Бори дигар кӯшиш кунед"))
            return false
        }
        val item = zone.item
        if (item == null || group.items.any { it.id == item.optString("id") })
            return commitGroup(GroupTarget.Page(zone.page, zone.cell, zone.dock))
        if (item.optString("kind") == "folder") {
            val drop = folderDrop(source, item, false)
            return commitGroup(GroupTarget.Folder(drop, drop.remaining.size))
        }
        if (item.optString("kind") == "widget") {
            feedback(tr("Choose a free cell or folder", "Выберите свободную ячейку или папку", "Хонаи холӣ ё ҷузвдонро интихоб кунед"))
            return false
        }
        if (zone.dock) {
            feedback(tr("Choose a free cell or folder", "Выберите свободную ячейку или папку", "Хонаи холӣ ё ҷузвдонро интихоб кунед"))
            return false
        }
        return commitGroup(GroupTarget.Create(tr("Folder", "Папка", "Ҷузвдон"), zone.page, item.getString("id")))
    }

    private fun stackShadow(touched: View, count: Int): View.DragShadowBuilder {
        val icon = (touched as ViewGroup).getChildAt(0)
        val side = dp(56)
        val inset = dp(6)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        return object : View.DragShadowBuilder(touched) {
            override fun onProvideShadowMetrics(size: android.graphics.Point, touch: android.graphics.Point) {
                size.set(side + inset * 4, side + inset * 4)
                touch.set(size.x / 2, size.y / 2)
            }
            override fun onDrawShadow(canvas: android.graphics.Canvas) {
                for (i in 2 downTo 0) {
                    val offset = (inset * (i + 1)).toFloat()
                    paint.color = if (i == 0) Color.WHITE else if (i == 1) 0xff8cb4fa.toInt() else 0xff154ba3.toInt()
                    canvas.drawRoundRect(offset, offset, offset + side, offset + side, inset * 2f, inset * 2f, paint)
                }
                canvas.save()
                canvas.translate(inset.toFloat(), inset.toFloat())
                canvas.scale(side.toFloat() / icon.width.coerceAtLeast(1), side.toFloat() / icon.height.coerceAtLeast(1))
                icon.draw(canvas)
                canvas.restore()
                val x = side.toFloat()
                val y = inset * 2.5f
                paint.color = 0xff0646ab.toInt()
                canvas.drawCircle(x, y, y, paint)
                paint.color = Color.WHITE
                paint.textSize = dp(if (count < 100) 16 else 12).toFloat()
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.textAlign = android.graphics.Paint.Align.CENTER
                canvas.drawText(count.toString(), x, y - (paint.ascent() + paint.descent()) / 2, paint)
            }
        }
    }

    private fun installDragSource(view: View, source: DrawerDrag) {
        var tracking = false
        var startX = 0f
        var startY = 0f
        val hold = Runnable {
            if (tracking && view.isAttachedToWindow) {
                holdingTile = true
                view.parent?.requestDisallowInterceptTouchEvent(true)
                // Let a delegated double-tap-and-hold move before opening a menu.
                if (selection != null || readerOwnsGesture || source.member != null) view.cancelLongPress()
            }
        }
        view.setOnTouchListener { touched, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (source.member != null) readerOwnsGesture = a11y.isTouchExplorationEnabled
                    val group = selection
                    tracking = !locked() && if (group == null) !(readerOwnsGesture && focusMode()) else source in group.items
                    startX = event.rawX
                    startY = event.rawY
                    if (tracking) touched.postDelayed(hold, 240)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (tracking && holdingTile && !contentDrag && event.pointerCount == 1 &&
                        abs(event.rawY - startY) + abs(event.rawX - startX) > dp(14)) {
                        val owner = if (source.member != null) touched else launcherMount ?: return@setOnTouchListener false
                        activeDrawerDrag = source
                        dragReader = readerOwnsGesture || screenReaderActive()
                        dragX = event.rawX.toInt()
                        dragY = event.rawY.toInt()
                        contentDrag = true
                        val group = selection
                        val shadow = if (group == null) View.DragShadowBuilder(touched) else stackShadow(touched, group.items.size)
                        val started = owner.startDragAndDrop(ClipData.newPlainText("launcher", ""), shadow, source, 0)
                        if (started) {
                            touched.cancelLongPress()
                            if (group != null) {
                                updateSelection()
                                speakDrag(pageLabel(page))
                            } else if (source.id != null) {
                                hiddenSource = touched
                                touched.alpha = 0f
                            }
                        } else {
                            activeDrawerDrag = null
                            contentDrag = false
                            dragReader = false
                        }
                        return@setOnTouchListener started
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP -> {
                    val showMenu = selection == null && tracking && (readerOwnsGesture || source.member != null) && holdingTile && !contentDrag &&
                        event.actionMasked == MotionEvent.ACTION_UP && event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()
                    touched.removeCallbacks(hold)
                    tracking = false
                    holdingTile = false
                    touched.parent?.requestDisallowInterceptTouchEvent(false)
                    if (showMenu) {
                        touched.isPressed = false
                        return@setOnTouchListener touched.performLongClick()
                    }
                }
            }
            false
        }
    }

    private fun preserveMemberTargets(folder: JSONObject, keys: List<String>) {
        val targets = folder.optJSONObject("memberTargets") ?: JSONObject()
        keys.forEach { key -> importedTargets[key]?.let { targets.put(key, it) } }
        if (targets.length() > 0) folder.put("memberTargets", targets)
    }

    private fun addToFolder(source: JSONObject, folder: JSONObject) {
        val key = source.optString("key")
        val previous = members(folder)
        val updated = JSONObject(folder.toString()).put("members", JSONArray((previous + key).distinct()))
        preserveMemberTargets(updated, listOf(key))
        val rows = itemRows().filterNot { it.optString("id") == source.optString("id") }
        saveItems(rows.map { if (it.optString("id") == folder.optString("id")) updated else it })
        val label = folder.optString("name")
        Diagnostics.event("Layout", "Added to folder", "$key: $label")
        feedback(tr("Moved to folder $label", "Перемещено в папку $label", "Ба ҷузвдони $label кӯчонда шуд"))
    }

    private var iconTarget: String? = null
    private var pickerDialog: Dialog? = null

    private fun widgetSize(info: AppWidgetProviderInfo): Pair<Int,Int> {
        val targetW = if (Build.VERSION.SDK_INT >= 31) info.targetCellWidth else 0
        val targetH = if (Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0
        return computeWidgetSpan(
            info.minWidth, info.minHeight, targetW, targetH,
            resources.displayMetrics.density, homeColumns(), minOf(5, homeRows())
        )
    }

    private fun chooseWidget(item: JSONObject? = null, forceDock: Boolean = false) {
        if (locked() || pickerDialog != null) return
        val dialog = fullScreenDialog()
        pickerDialog = dialog
        val body = column().apply {
            setBackgroundColor(palette.background)
            setPadding(dp(14),dp(28),dp(14),dp(20))
        }
        val header = row()
        header.addView(iconButton(R.drawable.ui_back, tr("Back","Назад","Бозгашт")) { dialog.dismiss() })
        header.addView(text(tr("Add widget","Добавить виджет","Иловаи виҷет"),23f,true))
        body.addView(header)
        val loading = ProgressBar(this)
        body.addView(loading)
        dialog.setOnDismissListener { if (pickerDialog === dialog) pickerDialog = null }
        dialog.setContentView(body)
        dialog.show()
        dialog.window?.apply {
            setLayout(-1,-1)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            applyNavigationAppearance(this)
        }
        fun bind(info: AppWidgetProviderInfo, dock: Boolean) {
            Diagnostics.event("Widget", "Bind reconnect=${item != null} dock=$dock", info.provider.flattenToString())
            if (dock && item == null) {
                val (baseW, baseH) = widgetSize(info)
                val w = baseW.coerceIn(1, dockColumns())
                val h = baseH.coerceIn(1, dockRows())
                if (findFreeDockWidgetSlot(itemRows(), dockPage, dockPages(), dockRows(), dockColumns(), w, h) == null) {
                    feedback(tr("Not enough space in the dock for this widget",
                        "В док-баре недостаточно места для этого виджета",
                        "Дар лавҳа барои ин виҷет ҷойи холӣ намерасад"))
                    return
                }
            }
            reconnecting = item?.optString("id")
            pendingWidgetDock = if (item != null) isDockItem(item) else dock
            pendingWidget = host.allocateAppWidgetId()
            if (widgetManager.bindAppWidgetIdIfAllowed(pendingWidget, info.profile, info.provider, null)) configureWidget()
            else {
                val bind = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingWidget)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
                @Suppress("DEPRECATION")
                runCatching { startActivityForResult(bind, 90) }.onFailure { Diagnostics.failure("Widget", it); discardWidget() }
            }
        }
        fun chooseDestination(info: AppWidgetProviderInfo) {
            if (item != null) {
                bind(info, isDockItem(item))
                return
            }
            if (forceDock) {
                bind(info, true)
                return
            }
            if (!Store.bool("dock", true)) {
                bind(info, false)
                return
            }
            choose(
                tr("Where to place the widget?", "Куда разместить виджет?", "Виҷетро куҷо ҷойгир кунем?"),
                listOf(
                    tr("Home screen", "На рабочий стол", "Ба мизи корӣ"),
                    tr("Dock", "В док-бар", "Ба лавҳа")
                )
            ) { choice -> bind(info, choice == 1) }
        }
        val requested = when (item?.optString("label")) {
            "Samsung Music" -> "com.sec.android.app.music"
            "Часы и дата" -> "com.android.deskclock"
            else -> ""
        }
        val includeShortcuts = item == null && !forceDock
        val lockedApps = if (includeShortcuts) {
            apps.filter { Store.bool("lock_${it.key}") }.map { it.info.applicationInfo.packageName to it.info.user }.toSet()
        } else emptySet()
        executor.execute {
            fun resolveAppLabel(pkg: String, profile: UserHandle): String =
                runCatching {
                    appsApi.getApplicationInfo(pkg, 0, profile)?.let { packageManager.getApplicationLabel(it).toString() }
                }.getOrNull()?.takeIf(String::isNotBlank)
                    ?: runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
                        .getOrDefault(pkg)

            val entries = mutableListOf<WidgetCatalogue.Entry>()
            val seenConfigs = mutableSetOf<Pair<UserHandle, String>>()
            val seenShortcuts = mutableSetOf<Triple<UserHandle, String, String>>()
            val hasShortcutHost = includeShortcuts && appsApi.hasShortcutHostPermission()

            for (profile in users.userProfiles) {
                runCatching { widgetManager.getInstalledProvidersForProfile(profile) }.getOrDefault(emptyList()).forEach { info ->
                    val pkg = info.provider.packageName
                    val app = resolveAppLabel(pkg, info.profile)
                    val label = runCatching { info.loadLabel(packageManager) }.getOrNull()?.takeIf(String::isNotBlank) ?: app
                    entries += WidgetCatalogue.Entry(WidgetCatalogue.Item.Widget(info, widgetSize(info)), pkg, info.profile, app, label)
                }
                if (includeShortcuts) {
                    runCatching { appsApi.getShortcutConfigActivityList(null, profile) }.getOrDefault(emptyList()).forEach { info ->
                        val pkg = info.componentName.packageName
                        if (seenConfigs.add(info.user to info.componentName.flattenToString())) {
                            val app = resolveAppLabel(pkg, info.user)
                            val label = runCatching { info.label?.toString()?.trim() }
                                .getOrNull()?.takeIf(String::isNotBlank) ?: app
                            entries += WidgetCatalogue.Entry(WidgetCatalogue.Item.ShortcutConfig(info), pkg, info.user, app, label)
                        }
                    }
                    if (hasShortcutHost) {
                        val query = LauncherApps.ShortcutQuery().setQueryFlags(
                            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                                LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                        )
                        runCatching { appsApi.getShortcuts(query, profile) }.getOrNull().orEmpty()
                            .filter { it.isEnabled && (it.`package` to it.userHandle) !in lockedApps }
                            .forEach { info ->
                                val pkg = info.`package`
                                if (seenShortcuts.add(Triple(info.userHandle, pkg, info.id))) {
                                    val app = resolveAppLabel(pkg, info.userHandle)
                                    val label = shortcutDisplayLabel(info)
                                    entries += WidgetCatalogue.Entry(WidgetCatalogue.Item.SystemShortcut(info), pkg, info.userHandle, app, label)
                                }
                            }
                    }
                }
            }
            val sorted = entries.sortedWith(
                compareBy({ it.packageName != requested }, { it.app.lowercase() }, { it.sortOrder }, { it.label.lowercase() })
            )
            val previous = if (item != null) {
                val target = item.optString("provider")
                sorted.firstOrNull { (it.item as? WidgetCatalogue.Item.Widget)?.info?.provider?.flattenToString() == target }
                    ?.item as? WidgetCatalogue.Item.Widget
            } else null
            runOnUiThread {
                if (!dialog.isShowing || isDestroyed) return@runOnUiThread
                body.removeView(loading)
                if (previous != null) {
                    dialog.dismiss()
                    bind(previous.info, isDockItem(item!!))
                } else WidgetCatalogue(this, iconLoads, appsApi) { chosen ->
                    dialog.dismiss()
                    when (chosen) {
                        is WidgetCatalogue.Item.Widget -> chooseDestination(chosen.info)
                        is WidgetCatalogue.Item.ShortcutConfig -> startShortcutConfig(chosen.info)
                        is WidgetCatalogue.Item.SystemShortcut -> pinSystemShortcut(chosen.info)
                    }
                }.install(body, sorted)
            }
        }
    }

    private fun configureWidget() {
        val info = widgetManager.getAppWidgetInfo(pendingWidget)
        val previous = itemRows().firstOrNull { it.optString("id") == reconnecting }
        if (info?.configure == null) { saveWidget(); return }
        try { host.startAppWidgetConfigureActivityForResult(this, pendingWidget, 0, 91, null) }
        catch (failure: Exception) {
            Diagnostics.failure("Widget", failure)
            discardWidget()
            message(tr("Widget configuration unavailable", "Настройка виджета недоступна", "Танзими виҷет дастнорас аст"))
        }
    }

    private fun discardWidget() {
        if (pendingWidget != -1) runCatching { host.deleteAppWidgetId(pendingWidget) }.onFailure { Diagnostics.failure("Widget", it) }
        pendingWidget = -1
        pendingWidgetDock = false
        reconnecting = null
    }

    private fun saveWidget() {
        val info = widgetManager.getAppWidgetInfo(pendingWidget)
        if (info == null) { discardWidget(); return }
        val (baseW, baseH) = widgetSize(info)
        val widgetId = pendingWidget
        val placeInDock = pendingWidgetDock
        val reconnectId = reconnecting
        pendingWidget = -1
        pendingWidgetDock = false
        reconnecting = null
        val label = info.loadLabel(packageManager).toString()
        val item = JSONObject().put("id", UUID.randomUUID().toString()).put("kind", "widget")
            .put("widgetId", widgetId)
            .put("label", label).put("provider", info.provider.flattenToString())
            .put("widgetProfile", users.getSerialNumberForUser(info.profile))
        val current = itemRows()
        val original = current.firstOrNull { it.optString("id") == reconnectId }
        if (original != null) {
            listOf("id", "page", "width", "height", "row", "col", "dock").forEach { name ->
                if (original.has(name)) item.put(name, original.get(name))
            }
            saveItems(current.map { if (it.optString("id") == original.optString("id")) item else it })
            return
        }
        if (placeInDock) {
            val w = baseW.coerceIn(1, dockColumns())
            val h = baseH.coerceIn(1, dockRows())
            val slot = findFreeDockWidgetSlot(current, dockPage, dockPages(), dockRows(), dockColumns(), w, h)
            if (slot == null) {
                runCatching { host.deleteAppWidgetId(widgetId) }.onFailure { Diagnostics.failure("Widget", it) }
                feedback(tr("Not enough space in the dock for this widget",
                    "В док-баре недостаточно места для этого виджета",
                    "Дар лавҳа барои ин виҷет ҷойи холӣ намерасад"))
                return
            }
            CellMap(current.filter { location(it, slot.page, true) }, dockRows(), dockColumns()).pin()
            item.put("dock", true).put("page", slot.page)
                .put("row", slot.cell.row).put("col", slot.cell.col)
                .put("width", w).put("height", h)
            dockPage = slot.page
            saveItems(current + item)
            rebuildDock()
            feedback(tr("Widget “$label” added to the dock", "Виджет «$label» добавлен в док-бар",
                "Виҷети «$label» ба лавҳа илова шуд"))
            return
        }
        val slot = findFreeHomeArea(current, page.coerceAtLeast(0), pages, homeRows(), homeColumns(), baseW, baseH)
        if (slot == null) {
            runCatching { host.deleteAppWidgetId(widgetId) }.onFailure { Diagnostics.failure("Widget", it) }
            feedback(tr("This page is full", "На этой странице нет места", "Ин саҳифа пур аст"))
            return
        }
        if (slot.page < pages) {
            CellMap(current.filter { location(it, slot.page, false) }, homeRows(), homeColumns()).pin()
        }
        item.put("page", slot.page)
            .put("row", slot.cell.row).put("col", slot.cell.col)
            .put("width", baseW).put("height", baseH)
        page = slot.page
        saveItems(current + item)
        feedback(widgetAddedMessage(this, label))
    }

    private val widgetViews = mutableMapOf<Int, WeakReference<AppWidgetHostView>>()

    private fun resizeHost(widget: AppWidgetHostView, width: Int, height: Int, dock: Boolean = false) {
        val cols = if (dock) dockColumns() else homeColumns()
        val area = resources.configuration.screenWidthDp - if (dock) 16 else Store.int("margin", 12) * 2
        val widthDp = (area * width / cols).coerceAtLeast(1)
        val heightDp = if (dock) {
            val rowDp = Store.int("dockHeight", 74).coerceIn(60, 120)
            rowDp * height
        } else {
            (Store.int("iconSize", 54).coerceIn(24, 68) + 36) * height
        }
        applyWidgetSize(widget, widthDp, heightDp)
    }

    @Suppress("DEPRECATION")
    private fun applyWidgetSize(widget: AppWidgetHostView, widthDp: Int, heightDp: Int) {
        if (swiping()) { deferredSizes[widget] = widthDp to heightDp; return }
        runCatching { widget.updateAppWidgetSize(null, widthDp, heightDp, widthDp, heightDp) }
            .onFailure { Diagnostics.failure("Widget", it) }
    }

    private fun clockTitle() = tr("Clock and date", "Часы и дата", "Соат ва сана")

    private fun chooseClockRow(existing: JSONObject? = null) {
        val at = existing?.optInt("page") ?: page
        val id = existing?.getString("id") ?: UUID.randomUUID().toString()
        val rows = itemRows()
        val grid = CellMap(rows.filter { location(it, at, false) }, homeRows(), homeColumns())
        grid.pin()
        val slots = grid.clockSlots(id)
        if (slots.isEmpty()) {
            feedback(tr("No free cells on this page", "На странице нет свободных ячеек", "Дар саҳифа хонаи холӣ нест"))
            return
        }
        val labels = slots.map { cell ->
            val r = cell.row + 1
            tr("Row $r", "Строка $r", "Сатри $r")
        }
        val revision = Store.homeRevision
        choose(clockTitle(), labels, slots.indexOfFirst { it.row == existing?.optInt("row") }) { index ->
            if (locked() || revision != Store.homeRevision) return@choose
            val cell = slots[index]
            val item = rows.firstOrNull { it.optString("id") == id } ?: JSONObject()
                .put("id", id).put("kind", "widget").put("builtInClock", true).put("label", clockTitle()).put("page", at)
            item.put("row", cell.row).put("col", cell.col).put("width", cell.width).put("height", 1)
            saveItems(if (existing == null) rows + item else rows)
            feedback(clockTitle() + ", " + labels[index])
        }
    }

    private fun importedClock(item: JSONObject, label: String): View = column().apply {
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setPadding(dp(14), 0, dp(8), 0)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        fun TextClock.configurePart() {
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            if (!locked()) {
                setOnLongClickListener { widgetMenu(item, label); true }
                customActions(this, widgetActions(item, label, direct = true))
            }
        }
        val clockColor = homeControlColor()
        val clockScale = Store.int("clockScale",100).coerceIn(65,150) / 100f
        addView(TextClock(this@HomeActivity).apply {
            configurePart()
            setTextColor(clockColor)
            textSize = 62f * clockScale
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            includeFontPadding = false
            format12Hour = "h:mm a"
            format24Hour = "HH:mm"
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(16, (62 * clockScale).toInt(), 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        })
        addView(TextClock(this@HomeActivity).apply {
            configurePart()
            setTextColor(clockColor)
            textSize = 18f * clockScale
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            val date = android.text.format.DateFormat.getBestDateTimePattern(language(), "EEEEdMMMM")
            format12Hour = date
            format24Hour = date
            maxLines = 2
        })
    }

    private fun replaceDeferredWidget(slot: View, item: JSONObject) {
        if (swiping() || deferredWidgets[slot] !== item) return
        val parent = slot.parent as? ViewGroup ?: return
        val index = parent.indexOfChild(slot)
        if (index < 0) return
        deferredWidgets.remove(slot)
        val widget = hosted(item)
        parent.removeViewAt(index)
        parent.addView(widget,index)
    }

    private fun hosted(item: JSONObject): View {
        if (swiping()) {
            val slot = FrameLayout(this)
            deferredWidgets[slot] = item
            slot.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.post { if (v.isAttachedToWindow) replaceDeferredWidget(v,item) }
                }
                override fun onViewDetachedFromWindow(v: View) = Unit
            })
            return slot
        }
        val widgetId = item.optInt("widgetId", -1)
        val info = if (widgetId < 0) null else runCatching { widgetManager.getAppWidgetInfo(widgetId) }
            .onFailure { Diagnostics.failure("Widget", it) }.getOrNull()?.takeIf { provider ->
                val expected = item.optString("provider")
                (expected.isEmpty() || expected == provider.provider.flattenToString()) &&
                    (!item.has("widgetProfile") || item.optLong("widgetProfile") == users.getSerialNumberForUser(provider.profile))
            }
        val label = item.optString("label").ifBlank { tr("Widget", "Виджет", "Виҷет") }
        val reused = widgetViews[widgetId]?.get()?.takeIf { view ->
            info != null && view.appWidgetId == widgetId && view.appWidgetInfo?.provider == info.provider &&
                view.appWidgetInfo?.profile == info.profile
        }
        val widget = reused ?: info?.let { provider ->
            runCatching { host.createView(this, widgetId, provider) }.onFailure { Diagnostics.failure("Widget", it) }.getOrNull()
        }
        if (widget == null && (item.optBoolean("builtInClock") || label == "Часы и дата")) {
            return importedClock(item, clockTitle())
        }
        if (widget == null) return Button(this).apply {
            text = label + " · " + tr("Reconnect widget", "Подключить виджет", "Пайвасти виҷет")
            setOnClickListener { chooseWidget(item) }
            if (!locked()) {
                setOnLongClickListener { widgetMenu(item, label); true }
                customActions(this, widgetActions(item, label, direct = true))
            }
        }
        (widget.parent as? ViewGroup)?.removeView(widget)
        widgetViews[widgetId] = WeakReference(widget)
        val padding = if (Store.bool("fullWidgets")) android.graphics.Rect() else
            AppWidgetHostView.getDefaultPaddingForWidget(this,requireNotNull(info).provider,null)
        widget.setPadding(padding.left,padding.top,padding.right,padding.bottom)
        val inDock = isDockItem(item)
        val layoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val widthPx = right - left
            val heightPx = bottom - top
            if (widthPx > 0 && heightPx > 0 && (widthPx != oldRight - oldLeft || heightPx != oldBottom - oldTop)) {
                val density = resources.displayMetrics.density
                widget.post { applyWidgetSize(widget, (widthPx / density).toInt(), (heightPx / density).toInt()) }
            }
        }
        if (reused == null) widget.addOnLayoutChangeListener(layoutListener)
        else widget.post {
            if (widget.isAttachedToWindow && widget.width > 0 && widget.height > 0) {
                val density = resources.displayMetrics.density
                applyWidgetSize(widget, (widget.width / density).toInt(), (widget.height / density).toInt())
            }
        }
        val minHeightPx = if (inDock && info != null && info.minResizeHeight > 0 &&
            (info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL) != 0) {
            minOf(info.minHeight, info.minResizeHeight) + widget.paddingTop + widget.paddingBottom
        } else {
            (info?.minHeight ?: 0) + widget.paddingTop + widget.paddingBottom
        }
        val widgetDescription = if (inDock) "$label, " + tr("Dock widget", "Виджет в док-баре", "Виҷет дар лавҳа") else label
        return WidgetFrame().apply {
            minimumHeight = minHeightPx
            addView(widget, FrameLayout.LayoutParams(-1,-1))
            if (!locked()) {
                isFocusable = true
                contentDescription = widgetDescription
                setOnLongClickListener { widgetMenu(item, label); true }
                customActions(this, widgetActions(item, label, direct = true))
            }
            if (!locked() && Store.bool("widgetActionsButton")) addView(iconButton(R.drawable.ui_settings,
                "$widgetDescription, " + tr("Widget actions", "Действия с виджетом", "Амалҳои виҷет")) { widgetMenu(item, label) },
                FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM or Gravity.END))
        }
    }

    private inner class WidgetFrame : FrameLayout(this@HomeActivity) {
        private var press: MotionEvent? = null
        private val hold = Runnable {
            val down = press ?: return@Runnable
            if (!isAttachedToWindow) { clearPress(); return@Runnable }
            val cancel = MotionEvent.obtain(down).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            clearPress()
            performLongClick()
        }

        private fun clearPress() {
            removeCallbacks(hold)
            press?.recycle()
            press = null
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    clearPress()
                    if (isLongClickable) {
                        press = MotionEvent.obtain(event)
                        postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                    }
                }
                MotionEvent.ACTION_MOVE -> press?.let {
                    val slop = ViewConfiguration.get(context).scaledTouchSlop
                    if (abs(event.x - it.x) > slop || abs(event.y - it.y) > slop) clearPress()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> clearPress()
            }
            val handled = super.dispatchTouchEvent(event)
            return handled || press != null
        }

        override fun onDetachedFromWindow() {
            clearPress()
            super.onDetachedFromWindow()
        }
    }

    private fun widgetActions(item: JSONObject, name: String, direct: Boolean): List<Pair<String, () -> Unit>> {
        val inDock = isDockItem(item)
        val actions = mutableListOf(
            tr("Resize", "Изменить размер", "Тағйири андоза") to {
                val mode = Store.text("widgetResizeMode", "auto")
                if (mode == "dialog" || direct || mode == "auto" && screenReaderActive()) resizeWidgetDialog(item)
                else resizeWidgetFrame(item, name)
            }
        )
        if (inDock) {
            val dockPageCount = dockPages()
            if (dockPageCount > 1) {
                actions += tr("Move to a dock page", "Переместить на страницу док-бара", "Кӯчондан ба саҳифаи лавҳа") to {
                    choose(
                        tr("Dock page", "Страница док-бара", "Саҳифаи лавҳа"),
                        (1..dockPageCount).map { tr("Page $it", "Страница $it", "Саҳифаи $it") },
                        item.optInt("page")
                    ) { target -> moveWidgetToDockPage(item, target) }
                }
            }
            actions += tr("Move to home screen", "Переместить на рабочий стол", "Кӯчондан ба мизи корӣ") to {
                chooseHomePage(tr("Move to home screen", "Переместить на рабочий стол", "Кӯчондан ба мизи корӣ"), page) { target ->
                    moveWidgetToHome(item, target)
                }
            }
        } else {
            if (item.optBoolean("builtInClock")) {
                actions.add(0, tr("Choose a row", "Выбрать строку", "Интихоби сатр") to { chooseClockRow(item) })
            }
            actions += tr("Move to a page", "Переместить на страницу", "Кӯчондан ба саҳифа") to { pickPage(item) }
            if (Store.bool("dock", true) && !item.optBoolean("builtInClock")) {
                actions += tr("Move to the dock", "Переместить в док-бар", "Кӯчондан ба лавҳаи поён") to {
                    moveWidgetToDock(item)
                }
            }
        }
        actions += tr("Remove widget", "Убрать виджет", "Ҳазфи виҷет") to { removeItem(item) }
        if (direct) actions += tr("Widget actions", "Действия с виджетом", "Амалҳои виҷет") to { widgetMenu(item, name) }
        return actions
    }

    private fun moveWidgetToDock(item: JSONObject) {
        if (locked()) return
        val rows = itemRows()
        val source = rows.firstOrNull { it.optString("id") == item.optString("id") } ?: return
        val label = itemLabel(source)
        val w = source.optInt("width", 1).coerceIn(1, dockColumns())
        val h = source.optInt("height", 1).coerceIn(1, dockRows())
        val slot = findFreeDockWidgetSlot(rows.filterNot { it === source }, dockPage, dockPages(), dockRows(), dockColumns(), w, h)
        if (slot == null) {
            feedback(tr("Not enough space in the dock for this widget",
                "В док-баре недостаточно места для этого виджета",
                "Дар лавҳа барои ин виҷет ҷойи холӣ намерасад"))
            return
        }
        CellMap(rows.filter { location(it, source.optInt("page"), false) }, homeRows(), homeColumns()).pin()
        CellMap(rows.filter { location(it, slot.page, true) }, dockRows(), dockColumns()).pin()
        source.put("dock", true).put("page", slot.page)
            .put("row", slot.cell.row).put("col", slot.cell.col)
            .put("width", w).put("height", h)
        dockPage = slot.page
        saveItems(rows)
        rebuildDock()
        feedback(tr("Widget “$label” moved to the dock", "Виджет «$label» перемещён в док-бар",
            "Виҷети «$label» ба лавҳа кӯчонда шуд"))
    }

    private fun moveWidgetToDockPage(item: JSONObject, targetPage: Int) {
        if (locked() || targetPage !in 0 until dockPages()) return
        val rows = itemRows()
        val source = rows.firstOrNull { it.optString("id") == item.optString("id") } ?: return
        if (source.optInt("page") == targetPage) {
            feedback(tr("Already on this page", "Уже на этой странице", "Аллакай дар ин саҳифа аст"))
            return
        }
        val label = itemLabel(source)
        val w = source.optInt("width", 1).coerceIn(1, dockColumns())
        val h = source.optInt("height", 1).coerceIn(1, dockRows())
        val targetGrid = CellMap(rows.filter { location(it, targetPage, true) }, dockRows(), dockColumns())
        val cell = targetGrid.findSpace(w, h, dockRows())
        if (cell == null) {
            feedback(tr("Not enough space on this dock page",
                "На этой странице док-бара недостаточно места",
                "Дар ин саҳифаи лавҳа ҷойи холӣ намерасад"))
            return
        }
        CellMap(rows.filter { location(it, source.optInt("page"), true) }, dockRows(), dockColumns()).pin()
        targetGrid.pin()
        source.put("dock", true).put("page", targetPage)
            .put("row", cell.row).put("col", cell.col)
            .put("width", w).put("height", h)
        dockPage = targetPage
        saveItems(rows)
        rebuildDock()
        val num = targetPage + 1
        feedback(tr("Widget “$label” moved to dock page $num", "Виджет «$label» перемещён на страницу $num док-бара",
            "Виҷети «$label» ба саҳифаи $num-и лавҳа кӯчонда шуд"))
    }

    private fun moveWidgetToHome(item: JSONObject, targetPage: Int) {
        if (locked() || targetPage !in 0 until minOf(20, pages + 1)) return
        val rows = itemRows()
        val source = rows.firstOrNull { it.optString("id") == item.optString("id") } ?: return
        val label = itemLabel(source)
        val w = source.optInt("width", 1).coerceIn(1, homeColumns())
        val h = source.optInt("height", 1).coerceIn(1, minOf(5, homeRows()))
        val cell = if (targetPage < pages) {
            CellMap(rows.filter { location(it, targetPage, false) }, homeRows(), homeColumns()).findSpace(w, h, homeRows())
        } else PocoLayout.Cell(0, 0, w, h)
        if (cell == null) {
            feedback(tr("Not enough space on this page", "На этой странице нет места", "Дар ин саҳифа ҷой нест"))
            return
        }
        CellMap(rows.filter { location(it, source.optInt("page"), true) }, dockRows(), dockColumns()).pin()
        if (targetPage < pages) {
            CellMap(rows.filter { location(it, targetPage, false) }, homeRows(), homeColumns()).pin()
        }
        source.remove("dock")
        source.put("page", targetPage).put("row", cell.row).put("col", cell.col)
            .put("width", w).put("height", h)
        page = targetPage
        saveItems(rows)
        val num = targetPage + 1
        feedback(tr("Widget “$label” moved to home, page $num", "Виджет «$label» перемещён на рабочий стол, страница $num",
            "Виҷети «$label» ба мизи корӣ, саҳифаи $num кӯчонда шуд"))
    }

    private fun widgetMenu(item: JSONObject, name: String) {
        if (locked()) return
        Diagnostics.event("Widget", "Open widget actions", name)
        val choices = widgetActions(item, name, direct = false)
        choose(name, choices.map { it.first }) { choices[it].second() }
    }

    private fun resizeWidgetDialog(item: JSONObject) {
        val inDock = isDockItem(item)
        val maxW = if (inDock) dockColumns() else homeColumns()
        val maxH = if (inDock) dockRows() else minOf(5, homeRows())
        number(tr("Widget width", "Ширина виджета", "Паҳнои виҷет"), item.optInt("width", if (inDock) 1 else 2).coerceIn(1, maxW), 1..maxW) { width ->
            if (maxH <= 1) saveWidgetSize(item, width, 1, "dialog")
            else number(tr("Widget height", "Высота виджета", "Баландии виҷет"), item.optInt("height", if (inDock) 1 else 2).coerceIn(1, maxH), 1..maxH) { height ->
                saveWidgetSize(item, width, height, "dialog")
            }
        }
    }

    private fun saveWidgetSize(item: JSONObject, width: Int, height: Int, method: String) {
        val id = item.optString("id")
        val rows = itemRows()
        val source = rows.firstOrNull { it.optString("id") == id } ?: return
        val inDock = isDockItem(source)
        val gridRows = if (inDock) dockRows() else homeRows()
        val gridCols = if (inDock) dockColumns() else homeColumns()
        val grid = CellMap(rows.filter { location(it, source.optInt("page"), inDock) }, gridRows, gridCols)
        val nextCell = grid.findResizeCell(source, width, height)
        if (nextCell == null) {
            widgetViews[source.optInt("widgetId")]?.get()?.let {
                resizeHost(it, source.optInt("width", if (inDock) 1 else 2), source.optInt("height", if (inDock) 1 else 2), inDock)
            }
            feedback(tr("Not enough space. Move nearby items first.", "Недостаточно места. Сначала переместите соседние значки.", "Ҷой нест. Аввал нишонаҳои ҳамсояро кӯчонед."))
            return
        }
        grid.pin()
        source.put("row", nextCell.row).put("col", nextCell.col).put("width", width).put("height", height)
        saveItems(rows)
        Diagnostics.event("Widget", "Resize ${width}x$height dock=$inDock method=$method", item.optString("provider"))
        feedback(tr("Widget size: $width by $height", "Размер виджета $width на $height", "Андозаи виҷет $width ба $height"))
    }

    private fun resizeWidgetFrame(item: JSONObject, label: String) {
        val inDock = isDockItem(item)
        val maxW = if (inDock) dockColumns() else homeColumns()
        val maxH = if (inDock) dockRows() else minOf(5, homeRows())
        val dialog = Dialog(this)
        val area = FrameLayout(this).apply { setBackgroundColor(0x90000000.toInt()) }
        val widget = widgetViews[item.optInt("widgetId")]?.get()?.takeIf { it.isAttachedToWindow }
        val oldSize = item.optInt("width", if (inDock) 1 else 2).coerceIn(1, maxW) to
            item.optInt("height", if (inDock) 1 else 2).coerceIn(1, maxH)
        var size = oldSize
        val frame = FrameLayout(this).apply {
            isClickable = true
            background = card(palette.surface, 12).apply { setStroke(dp(2), palette.accent) }
        }
        val originalParent = widget?.parent as? ViewGroup
        val originalPosition = if (widget != null) originalParent?.indexOfChild(widget) ?: -1 else -1
        val originalParams = widget?.layoutParams
        if (widget != null && originalParent != null) {
            originalParent.removeView(widget)
            frame.addView(widget, FrameLayout.LayoutParams(-1,-1).apply { setMargins(dp(11),dp(11),dp(11),dp(11)) })
        } else frame.addView(text(label, 16f, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1,-1))
        val done = compactButton(tr("Done", "Готово", "Тайёр")) { dialog.dismiss() }.apply { background = card(palette.surface, 20) }
        area.addView(frame, FrameLayout.LayoutParams(dp(120), dp(80), Gravity.CENTER))
        area.addView(done, FrameLayout.LayoutParams(dp(144), dp(48), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { topMargin = dp(20) })
        val scale = {
            ((area.width - dp(24)).coerceAtLeast(dp(32)) / maxW) to ((area.height - dp(125)).coerceAtLeast(dp(120)) / maxH.coerceAtLeast(1))
        }
        fun updateFrame() {
            val (cellWidth, cellHeight) = scale()
            frame.layoutParams = frame.layoutParams.apply { width = cellWidth * size.first; height = cellHeight * size.second }
        }
        val edges = listOf(
            Triple(Gravity.TOP or Gravity.CENTER_HORIZONTAL, false, -1),
            Triple(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, false, 1),
            Triple(Gravity.LEFT or Gravity.CENTER_VERTICAL, true, -1),
            Triple(Gravity.RIGHT or Gravity.CENTER_VERTICAL, true, 1)
        )
        edges.forEach { (gravity, horizontal, sign) ->
            val handle = FrameLayout(this)
            handle.addView(View(this).apply { background = card(palette.accent, 6) },
                FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
            var start = 0f
            var original = size
            handle.setOnTouchListener { _, event ->
                val position = if (horizontal) event.rawX else event.rawY
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { start = position; original = size }
                    MotionEvent.ACTION_MOVE -> {
                        val (column, row) = scale()
                        val fraction = (position - start) * sign / ((if (horizontal) column else row) / 2f)
                        val change = kotlin.math.round(fraction).toInt()
                        val next = if (horizontal) (original.first + change).coerceIn(1, maxW) to original.second
                            else original.first to (original.second + change).coerceIn(1, maxH)
                        if (size != next) {
                            size = next
                            updateFrame()
                            widget?.let { resizeHost(it, size.first, size.second, inDock) }
                        }
                    }
                    MotionEvent.ACTION_UP -> handle.performClick()
                }
                true
            }
            frame.addView(handle, FrameLayout.LayoutParams(dp(32), dp(32), gravity))
        }
        area.setOnClickListener { dialog.dismiss() }
        dialog.setContentView(area)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setOnDismissListener {
            if (widget != null && widget.parent === frame) {
                frame.removeView(widget)
                if (originalParent?.isAttachedToWindow == true && originalParams != null) {
                    originalParent.addView(widget, originalPosition.coerceIn(0, originalParent.childCount), originalParams)
                }
            }
            if (!isDestroyed && !isFinishing && size != oldSize) saveWidgetSize(item, size.first, size.second, "frame")
        }
        dialog.show()
        dialog.window?.setLayout(-1,-1)
        area.post { updateFrame() }
    }

    @Deprecated("Framework result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            90 -> if (resultCode == RESULT_OK) configureWidget() else discardWidget()
            91 -> if (resultCode == RESULT_OK) saveWidget() else discardWidget()
            93 -> if (resultCode == RESULT_OK) receiveShortcutConfig(data)
            92 -> if (resultCode == RESULT_OK) {
                val uri = data?.data ?: return
                val key = iconTarget ?: return
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    Store.change("icon_$key" to uri.toString())
                    refreshAppPresentation(key)
                }.onFailure { message(tr("Could not open the image", "Не удалось открыть изображение", "Кушодани тасвир муяссар нашуд")) }
            }
        }
    }

    private fun turnPage(direction: Int) = selectPage(page+direction)

    private fun selectPage(target: Int) {
        val pager = homePager ?: return
        val index = target
        if (target !in 0 until pages || index == pager.currentItem) return
        pagerAnimation?.cancel()
        val effect = Store.text("effect","slide")
        val speed = Store.text("pageSpeed","custom")
        val duration = when(speed) {
            "slow" -> 440L
            "fast" -> 120L
            "normal" -> 235L
            else -> Store.int("animation",180).coerceIn(0,600).toLong()
        }
        val distance = index-pager.currentItem
        if (duration == 0L || effect == "none" || screenReaderActive() || abs(distance) != 1 || pager.width == 0 || !pager.beginFakeDrag()) {
            pager.setCurrentItem(index,false)
            return
        }
        val sign = if (pager.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1 else -1
        var previous = 0f
        val animation = android.animation.ValueAnimator.ofFloat(0f,(pager.width*distance*sign).toFloat())
        pagerAnimation = animation
        animation.duration = duration
        animation.addUpdateListener {
            val value = it.animatedValue as Float
            if (pager.isFakeDragging) pager.fakeDragBy(value-previous)
            previous = value
        }
        animation.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (pager.isFakeDragging) pager.endFakeDrag()
                if (homePager === pager) pager.setCurrentItem(index,false)
            }
        })
        animation.start()
    }

    private var pendingAssist: String? = null

    private fun handleAssist() {
        val action = Store.text("gesture_assist")
        lastApp = null
        pendingAssist = null
        endSelection()
        restoreFolder = null
        folderDialog?.dismiss()
        pickerDialog?.dismiss()
        if (choosing != null) finishChoosing()
        if (action.startsWith("app:") && !inventoryLoaded) pendingAssist = action
        else if (action.startsWith("app:") || action == "drawer" || action == "search")
            performLauncherAction(action)
    }

    private fun gesture(key: String, action: String = Store.text("gesture_$key")) {
        Diagnostics.event("Gesture", "Launcher gesture $key")
        if (action.isEmpty()) return
        if (Store.bool("gestureVibration")) root?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        performLauncherAction(action)
    }
    private fun performLauncherAction(action: String) {
        when (action) {
            "settings" -> settings()
            "drawer" -> openDrawer(false)
            "search" -> openDrawer(true)
            "screenSearch", "notifications", "quick", "lock" -> systemGesture(action)
            else -> if (action.startsWith("app:")) targetApp(action.removePrefix("app:"))
        }
    }

    private fun discardDrawer() {
        closingDrawer = false
        drawerDragging = false
        drawerLayer?.let { layer ->
            layer.animate().cancel()
            launcherMount?.removeView(layer)
        }
        drawerContent = null
        drawerLayer = null
        drawerList = null
        drawerRefresh = null
        jumpSection = null
        refreshFrequent = null
        drawerSearch = null
        drawerStyle = null
        drawerBackdrop = null
    }

    private fun resetHomeInput() {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        drawerSearch?.clearFocus()
        launcherMount?.requestApplyInsets()
        window.decorView.windowToken?.let { token ->
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(token, 0)
        }
    }

    private fun showHome(announce: Boolean = true) {
        val wasOpen = applications
        applications = false
        resetHomeInput()
        closingDrawer = false
        drawerDragging = false
        if (wasOpen) {
            drawerLayer?.apply {
                animate().cancel()
                visibility = View.GONE
                translationY = 0f
                clearFocus()
            }
            drawerList?.stopScroll()
            drawerSearch?.let { query ->
                if (query.text.isNotEmpty()) query.setText("")
            }
            drawerBackdrop?.setImageDrawable(null)
            if (!Store.bool("drawerRemember", true)) {
                drawerScroll = 0
                drawerOffset = 0
                (drawerList?.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(0, 0)
            }
        }
        val home = homeLayer ?: return
        home.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        home.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        homePager?.isUserInputEnabled = true
        if (wasOpen) applyWindow()
        if (!announce) return
        if (screenReaderActive()) restoreFocus(homeOrigin)
    }

    private fun closeDrawer() {
        if (selection != null) { endSelection(); return }
        if (!applications || closingDrawer) return
        closingDrawer = true
        val content = drawerLayer
        if (content == null) {
            showHome()
            return
        }
        if (drawerSearch?.hasFocus() == true && content.isAttachedToWindow) content.windowToken?.let { token ->
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(token, 0)
        }
        content.animate().translationY(content.height.toFloat()).setDuration(170).withEndAction {
            closingDrawer = false
            if (root === content && !isDestroyed) showHome()
        }.start()
    }

    private fun registerPosition(event: MotionEvent, initialize: Boolean = false) {
        val offsetX = event.rawX - event.x
        val offsetY = event.rawY - event.y
        gestureX = (0 until event.pointerCount).sumOf { event.getX(it).toDouble() }.toFloat() / event.pointerCount + offsetX
        gestureY = (0 until event.pointerCount).sumOf { event.getY(it).toDouble() }.toFloat() / event.pointerCount + offsetY
        if (initialize) { gestureStartX = gestureX; gestureStartY = gestureY }
    }

    private fun cancelTouch(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) readerFocus.cancel()
        if (closingDrawer) return true
        if (selection != null) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) readerOwnsGesture = a11y.isTouchExplorationEnabled
            return super.dispatchTouchEvent(event)
        }
        if (choosing != null) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // A paused reader can still be listed as an enabled accessibility service.
                readerOwnsGesture = a11y.isTouchExplorationEnabled
                pointers = 1
                if (activeDrawerDrag == null) contentDrag = false
                holdingTile = false
                drawerDragging = false
                registerPosition(event, true)
                val bounds = android.graphics.Rect()
                val desk = root?.getGlobalVisibleRect(bounds) == true
                val dockBounds = dockContainer?.let(::onScreen)
                val bottomZone = if (dockBounds != null) maxOf(dp(135), bounds.bottom - dockBounds.top)
                    else dp(if (Store.bool("dock", true)) 135 else 24)
                gestureFromBottom = desk && gestureStartY >= bounds.bottom - bottomZone
                val list = if (applications) drawerList else null
                drawerAtTop = list != null && !list.canScrollVertically(-1) &&
                    list.getGlobalVisibleRect(bounds) && bounds.contains(event.rawX.toInt(), event.rawY.toInt())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                pointers = maxOf(pointers, event.pointerCount)
                registerPosition(event, true)
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount == pointers) registerPosition(event)
                if (applications && drawerAtTop && !holdingTile && !contentDrag) {
                    val y = gestureY - gestureStartY
                    val x = gestureX - gestureStartX
                    if (!drawerDragging && y > dp(14) && y > abs(x) * 1.45f) {
                        cancelTouch(event)
                        drawerDragging = true
                    }
                    if (drawerDragging) {
                        drawerLayer?.translationY = y.coerceAtLeast(0f) * .62f
                        return true
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> if (drawerDragging) {
                drawerDragging = false
                drawerLayer?.animate()?.translationY(0f)?.setDuration(130)?.start()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (pointers == 1) registerPosition(event)
                val x = gestureX - gestureStartX
                val y = gestureY - gestureStartY
                val vertical = abs(y) > dp(61) && abs(y) > abs(x) * 1.4f
                if (applications) {
                    if (drawerDragging) {
                        drawerDragging = false
                        if (y > dp(61)) closeDrawer() else drawerLayer?.animate()?.translationY(0f)?.setDuration(130)?.start()
                        return true
                    }
                    if (drawerAtTop && vertical && y > 0) {
                        cancelTouch(event)
                        closeDrawer()
                        return true
                    }
                    return super.dispatchTouchEvent(event)
                }
                if (!contentDrag && vertical) {
                    val list = (homePager?.getChildAt(0) as? RecyclerView)
                    val scroll = list?.findViewHolderForAdapterPosition(page)?.itemView
                    val scrollable = scroll != null && onScreen(scroll)?.contains(gestureStartX.toInt(), gestureStartY.toInt()) == true &&
                        (scroll.canScrollVertically(1) || scroll.canScrollVertically(-1))
                    val key = verticalGestureKey(y < 0, readerOwnsGesture, pointers)
                    val assigned = Store.text("gesture_$key", if (y < 0) "drawer" else "")
                    val action = verticalGestureAction(key, assigned, gestureFromBottom, scrollable)
                    if (action.isNotBlank()) {
                        cancelTouch(event)
                        gesture(key, action)
                        return true
                    }
                }
                if (!contentDrag) {
                    val horizontal = abs(x) > dp(65) && abs(x) > abs(y) * 1.4f
                    if (horizontal) {
                        val area = android.graphics.Rect()
                        if (homePager?.getGlobalVisibleRect(area) == true &&
                            area.contains(gestureStartX.toInt(), gestureStartY.toInt())) {
                            // ViewPager2 already owns the complete touch stream, including
                            // scroll gestures relayed by the accessibility service.
                            return super.dispatchTouchEvent(event)
                        }
                        val totalDockPages = dockPages()
                        if (totalDockPages > 1 && dockContainer?.getGlobalVisibleRect(area) == true &&
                            area.contains(gestureStartX.toInt(), gestureStartY.toInt())) {
                            cancelTouch(event)
                            switchDock(if (x > 0) -1 else 1)
                            return true
                        }
                    }
                    if (!readerOwnsGesture && abs(x) < dp(12) && abs(y) < dp(12)) {
                        if (pointers == 2) gesture("tap2")
                        else if (event.eventTime - lastTap < 300) {
                            if (!Store.bool("doubleTapEmptyLock") || !onEmptyLockCell(event.rawX, event.rawY)) gesture("double")
                            lastTap = 0L
                        }
                        else lastTap = event.eventTime
                    }
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun refreshExternalLayout(announcement: String?) {
        if (isDestroyed || isFinishing) return
        if (swiping()) {
            settingsDue = true
            return
        }
        if (!temporaryPage) {
            val storedPages = Store.int("pages", 1).coerceIn(1, 20)
            if (storedPages != pages) {
                pages = storedPages
                page = page.coerceIn(0, pages - 1)
                render()
            } else {
                refreshSettings(iconsChanged = false)
            }
        } else {
            refreshSettings(iconsChanged = false)
        }
        if (!announcement.isNullOrBlank() && !leftHome) {
            @Suppress("DEPRECATION")
            launcherMount?.announceForAccessibility(announcement)
        }
    }

    companion object {
        @Volatile private var activeInstance: WeakReference<HomeActivity>? = null

        fun isInForeground(): Boolean {
            val activity = activeInstance?.get() ?: return false
            return !activity.isDestroyed && !activity.isFinishing && !activity.leftHome
        }

        fun notifyExternalLayoutChanged(announcement: String? = null) {
            val activity = activeInstance?.get() ?: return
            activity.runOnUiThread { activity.refreshExternalLayout(announcement) }
        }
    }
}
