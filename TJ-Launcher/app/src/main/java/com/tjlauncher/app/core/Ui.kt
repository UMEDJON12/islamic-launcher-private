package com.tjlauncher.app.core

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import androidx.fragment.app.FragmentActivity
import com.tjlauncher.app.R
import com.tjlauncher.app.diagnostics.Diagnostics
import com.tjlauncher.app.launcher.hasScreenReader
import java.io.File

open class BaseActivity : FragmentActivity() {
    private var activeTheme = ""
    protected var activeDark = false
        private set
    internal var pendingDownload: (() -> Unit)? = null
    private var activeLanguage = ""
    protected val dark: Boolean get() = when (Store.text("theme", "system")) {
        "light" -> false
        "dark" -> true
        else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }
    protected open val darkThemeRes: Int get() = R.style.DarkTheme
    protected open fun wallpaperAccent(): Int? =
        if (Build.VERSION.SDK_INT >= 27) getSystemService(android.app.WallpaperManager::class.java)
            ?.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb() else null

    val palette: Palette get() {
        val accent = Store.text("accent").takeIf { it.isNotEmpty() }?.let { runCatching { Color.parseColor(it) }.getOrNull() }
            ?: if (Store.bool("wallpaperColor")) wallpaperAccent() else null
        return if (dark) Palette(0xff000000.toInt(), 0xff1c1c1e.toInt(), 0xfff2f2f2.toInt(), 0xffb0b0b0.toInt(), accent ?: 0xff91dfb7.toInt())
        else Palette(0xfff5f5f5.toInt(), 0xffffffff.toInt(), 0xff111111.toInt(), 0xff555555.toInt(), accent ?: 0xff116344.toInt())
    }

    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(newBase.localized()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (dark) setTheme(darkThemeRes)
        super.onCreate(savedInstanceState)
        applyNavigationAppearance()
        activeLanguage = language().language
        activeTheme = Store.text("theme", "system")
        activeDark = dark
        Diagnostics.event("Theme", "mode=$activeTheme dark=$activeDark")
    }

    override fun onResume() {
        super.onResume()
        if (Store.runtime.getBoolean("storageError", false)) {
            Store.runtime.edit().remove("storageError").apply()
            message(tr("Save failed. Check free storage.", "Не удалось сохранить изменения. Проверьте свободное место.", "Сабт нашуд. Ҷойи холиро санҷед."))
        }
        if (activeLanguage != language().language || activeTheme != Store.text("theme", "system") || activeDark != dark) {
            Diagnostics.event("Theme", "configuration changed")
            recreate()
        }
    }

    fun dp(n: Int): Int = (n * resources.displayMetrics.density + 0.5f).toInt()
    fun card(color: Int = palette.surface, radius: Int = 18): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    protected open fun navigationBackdropColor(): Int = palette.background

    // A light background needs dark glyphs; status and navigation appearance are independent.
    @Suppress("DEPRECATION")
    protected fun applyNavigationAppearance(
        target: Window = window,
        color: Int = palette.background,
        lightIconsBackground: Boolean = !dark,
        lightStatusBackground: Boolean = !dark
    ) {
        val decor = target.decorView
        if (Build.VERSION.SDK_INT >= 29) target.isNavigationBarContrastEnforced = false
        target.navigationBarColor = if (Build.VERSION.SDK_INT >= 35 && target === window)
            Color.TRANSPARENT else color
        if (Build.VERSION.SDK_INT >= 30) {
            decor.windowInsetsController?.apply {
                val nav = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                val status = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                setSystemBarsAppearance(if (lightIconsBackground) nav else 0, nav)
                setSystemBarsAppearance(if (lightStatusBackground) status else 0, status)
            }
        } else {
            val nav = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val status = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            decor.systemUiVisibility = (decor.systemUiVisibility and (nav or status).inv()) or
                (if (lightIconsBackground) nav else 0) or (if (lightStatusBackground) status else 0)
        }
    }

    fun safeContent(view: View, includeIme: () -> Boolean = { true }) {
        Diagnostics.event("Render", javaClass.simpleName)
        // Target 35 enforces edge-to-edge. Paint only the three-button bar's
        // tappable strip (including side navigation in landscape), not the IME.
        if (Build.VERSION.SDK_INT >= 35) {
            val bottom = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            val left = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            val right = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            listOf(bottom, left, right).forEach { view.overlay.add(it) }
            fun updateNavigationBackdrop() {
                val insets = view.rootWindowInsets ?: return
                val nav = insets.getInsets(WindowInsets.Type.tappableElement())
                val color = navigationBackdropColor()
                bottom.color = color
                left.color = color
                right.color = color
                bottom.setBounds(0, (view.height - nav.bottom).coerceAtLeast(0), view.width, view.height)
                left.setBounds(0, 0, nav.left.coerceAtMost(view.width), view.height)
                right.setBounds((view.width - nav.right).coerceAtLeast(0), 0, view.width, view.height)
            }
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateNavigationBackdrop() }
            view.setTag(R.id.navigation_backdrop_refresh, Runnable { updateNavigationBackdrop() })
        }
        view.setOnApplyWindowInsetsListener { target, insets ->
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val keyboard = if (includeIme()) insets.getInsets(WindowInsets.Type.ime()).bottom else 0
                (target.getTag(R.id.navigation_backdrop_refresh) as? Runnable)?.run()
                target.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard))
            } else target.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, if (includeIme()) insets.systemWindowInsetBottom
                else minOf(insets.systemWindowInsetBottom, insets.stableInsetBottom))
            insets
        }
        setContentView(view)
        view.requestApplyInsets()
    }

    protected fun refreshNavigationBackdrop() {
        val content = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        (content?.getTag(R.id.navigation_backdrop_refresh) as? Runnable)?.run()
    }

    fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun screen(title: String, wallpaper: android.graphics.drawable.Drawable? = null, up: (() -> Unit)? = null): LinearLayout {
        val root = column().apply {
            if (wallpaper == null) setBackgroundColor(palette.background) else background = wallpaper
        }
        val header = row().apply { setPadding(dp(12), dp(6), dp(16), dp(6)) }
        if (up != null) header.addView(iconButton(R.drawable.ui_back, tr("Back", "Назад", "Бозгашт"), action = up),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(text(title, 23f, true), LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)
        val body = column().apply { setPadding(dp(16), dp(4), dp(16), dp(20)) }
        root.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(body)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        safeContent(root)
        return body
    }

    fun ripple(fill: Int = android.graphics.Color.TRANSPARENT, radius: Int = 16) =
        android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf((palette.accent and 0x00ffffff) or 0x26000000),
            card(fill, radius), card(Color.WHITE, radius))

    fun iconButton(icon: Int, label: String, color: Int = palette.title, action: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(color)
        contentDescription = label
        tooltipText = label
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        background = ripple()
        scaleType = ImageView.ScaleType.CENTER
        isFocusable = true
        setOnClickListener { action() }
    }

    fun compactButton(label: String, selected: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        isSelected = selected
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(if (selected) palette.accent else palette.title)
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(5), 0, dp(5), 0)
        background = ripple(if (selected) (palette.accent and 0x00ffffff) or 0x1a000000 else Color.TRANSPARENT, 12)
        setOnClickListener { action() }
    }

    fun LinearLayout.iconRow(icon: Int, label: String, action: () -> Unit) = button(label, action).apply {
        val mark = getDrawable(icon)?.mutate()
        mark?.setTint(palette.accent)
        setCompoundDrawablesRelativeWithIntrinsicBounds(mark, null, null, null)
        compoundDrawablePadding = dp(12)
    }

    fun text(value: String, size: Float = 16f, heading: Boolean = false): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(if (heading) palette.title else palette.secondary)
        setPadding(dp(5), dp(8), dp(5), dp(8))
        setTextIsSelectable(false)
        if (heading) {
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
    }

    fun LinearLayout.heading(value: String) { addView(text(value, 19f, true)) }
    fun LinearLayout.note(value: String): TextView = text(value).also { addView(it) }

    fun LinearLayout.button(label: String, action: () -> Unit): Button = Button(this@BaseActivity).apply {
        text = label
        isAllCaps = false
        setTextColor(palette.title)
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(0x24008558), card(), card(Color.WHITE))
        minHeight = dp(50)
        minimumHeight = dp(50)
        setPadding(dp(14), dp(7), dp(14), dp(7))
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setOnClickListener { action() }
        this@button.addView(this, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(3); bottomMargin = dp(3)
        })
    }

    protected var lastSettingTitle: String? = null

    fun LinearLayout.settingRow(title: String, hint: String, value: String = "", checked: Boolean? = null,
                                icon: Int? = null, selected: Boolean = false, action: (Boolean) -> Unit): (String) -> Unit {
        fun description(current: String) = listOf(title, hint, current).filter { it.isNotBlank() }.joinToString(", ")
        val line = row().apply {
            tag = title
            isSelected = selected
            minimumHeight = dp(60)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ripple(palette.surface)
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = description(value)
        }
        if (icon != null) line.addView(ImageView(this@BaseActivity).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(palette.accent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
        line.addView(column().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(text(title, 17f).apply {
                setTextColor(palette.title)
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(0, 0, dp(8), 0)
            })
            addView(text(hint, 14f).apply { setPadding(0, dp(4), dp(8), 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val control = if (checked == null) null else Switch(this@BaseActivity).apply {
            isChecked = checked
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            line.addView(this)
        }
        val valueLabel = if (value.isEmpty()) null else text(value, 15f).apply {
            maxWidth = minOf(dp(144), resources.displayMetrics.widthPixels / 3)
            setTextColor(palette.title)
            setPadding(0, 0, 0, 0)
            gravity = Gravity.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        if (valueLabel != null) line.addView(valueLabel, LinearLayout.LayoutParams(-2, -2))
        line.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = if (control == null) Button::class.java.name else Switch::class.java.name
                info.isCheckable = control != null
                info.isChecked = control?.isChecked == true
            }
        }
        line.setOnClickListener {
            lastSettingTitle = title
            control?.toggle()
            action(control?.isChecked == true)
        }
        addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
        return { next ->
            if (valueLabel != null && valueLabel.text.toString() != next) {
                valueLabel.text = next
                line.contentDescription = description(next)
            }
        }
    }

    fun LinearLayout.toggle(label: String, checked: Boolean, hint: String, changed: (Boolean) -> Unit) =
        settingRow(label, hint, checked = checked, action = changed)

    fun input(hint: String, initial: String = "", type: Int = InputType.TYPE_CLASS_TEXT): EditText =
        EditText(this).apply {
            this.hint = hint
            contentDescription = hint
            inputType = type
            setText(initial)
            minHeight = dp(52)
        }

    fun choose(title: String, options: List<String>, selected: Int = -1, action: (Int) -> Unit) {
        val builder = AlertDialog.Builder(this).setTitle(title)
        val click = android.content.DialogInterface.OnClickListener { dialog, index ->
            dialog.dismiss()
            Diagnostics.event("Menu", "index=$index", detail = "$title / ${options[index]}")
            action(index)
        }
        if (selected >= 0) builder.setSingleChoiceItems(options.toTypedArray(), selected, click)
        else builder.setItems(options.toTypedArray(), click)
        val dialog = builder.setNegativeButton(android.R.string.cancel, null).show()
        dialog.window?.let { applyNavigationAppearance(it) }
        if (selected in options.indices) dialog.listView.setSelection(selected)
    }

    fun edit(title: String, fields: List<EditText>, action: () -> Boolean) {
        val body = column().apply { setPadding(dp(18), dp(2), dp(18), dp(8)); fields.forEach { addView(it) } }
        val dialog = AlertDialog.Builder(this).setTitle(title)
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (action()) dialog.dismiss()
            }
        }
        dialog.show()
        dialog.window?.let { applyNavigationAppearance(it) }
    }

    fun number(label: String, value: Int, range: IntRange, changed: (Int) -> Unit) {
        val values = numberChoices(range, value)
        choose(label, values.map(Int::toString), values.indexOf(value.coerceIn(range))) { changed(values[it]) }
    }

    fun message(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()

    fun feedback(value: String) {
        message(value)
        if (hasScreenReader()) {
            window.peekDecorView()?.announceForAccessibility(value)
        }
    }

    @Deprecated("Runtime permission callback")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        com.tjlauncher.app.updates.UpdatePrompts.permissionResult(this,requestCode,
            grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
        if (requestCode != EXPORT_STORAGE_REQUEST) return
        val copy = pendingDownload
        pendingDownload = null
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) copy?.invoke()
        else feedback(tr("Storage access was denied", "Доступ к памяти не разрешён", "Дастрасӣ ба хотира иҷозат дода нашуд"))
    }

    fun openSystem(intent: android.content.Intent): Boolean {
        return try { startActivity(intent); true }
        catch (failure: Exception) {
            Diagnostics.failure("Intent", failure)
            message(tr("This action is unavailable on this device.", "Действие недоступно на этом устройстве.", "Ин амал дар ин дастгоҳ дастнорас аст."))
            false
        }
    }

    fun customActions(view: View, options: List<Pair<String, () -> Unit>>) {
        if (options.isNotEmpty()) customActions(view) { options }
    }

    // Resolve on node requests so cached tiles reflect profile changes, shortcuts and notifications.
    fun customActions(view: View, resolve: () -> List<Pair<String, () -> Unit>>) {
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            private var options = emptyList<Pair<String, () -> Unit>>()
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                options = resolve()
                options.forEachIndexed { index, option ->
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01ff0000 + index, option.first))
                }
            }
            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                val item = options.getOrNull(action - 0x01ff0000)
                if (item != null) {
                    Diagnostics.event("AccessibilityAction", "index=${action - 0x01ff0000}", detail = item.first)
                    item.second()
                    return true
                }
                return super.performAccessibilityAction(host, action, args)
            }
        }
    }
}

data class Palette(val background: Int, val surface: Int, val title: Int, val secondary: Int, val accent: Int)
