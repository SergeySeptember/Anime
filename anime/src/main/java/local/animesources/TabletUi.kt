package local.animesources

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

internal val Context.deviceLayout: DeviceLayout get() = resources.configuration.let {
    deviceLayout(it.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION,
        it.smallestScreenWidthDp, it.screenWidthDp, it.screenHeightDp)
}
internal val Context.isTablet: Boolean get() = deviceLayout in listOf(DeviceLayout.TabletLandscape, DeviceLayout.TabletPortrait)
internal val Context.isTabletWide: Boolean get() = deviceLayout == DeviceLayout.TabletLandscape
internal val Context.tabletRailWidth: Int get() = if (isTabletWide) 148 else 96
internal val Context.tabletContentWidth: Int get() = resources.configuration.screenWidthDp - tabletRailWidth - 40
internal const val OPEN_TABLET_SEARCH = "openTabletSearch"

internal fun Context.tabletNavigation(selected: Int, navigate: (Int) -> Unit) = column().apply {
    setPadding(dp(8), dp(18), dp(8), dp(12))
    setBackgroundColor(0xFF14171C.toInt())
    append(label(getString(R.string.app_name), 24f).apply {
        setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
    })
    val entries = listOf(Triple(0, R.string.home, R.drawable.tablet_home), Triple(1, R.string.catalog, R.drawable.tablet_catalog),
        Triple(2, R.string.library, R.drawable.tablet_library), Triple(4, R.string.settings, R.drawable.player_ic_settings))
    entries.forEach { (index, title, icon) ->
        append(LinearLayout(context).apply {
            tag = index
            orientation = if (isTabletWide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL or if (isTabletWide) Gravity.START else Gravity.CENTER_HORIZONTAL
            minimumHeight = dp(if (isTabletWide) 56 else 76)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            isClickable = true; isFocusable = true
            background = focusBackground(if (index == selected) 0xFF302D26.toInt() else 0xFF14171C.toInt())
            val color = if (index == selected) ACCENT else MUTED
            contentDescription = getString(title)
            addView(ImageView(context).apply {
                setImageResource(icon); imageTintList = ColorStateList.valueOf(color)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(label(getString(title), if (isTabletWide) 13f else 11f).apply {
                setTextColor(color); maxLines = 2
                gravity = if (isTabletWide) Gravity.START else Gravity.CENTER
            }, LinearLayout.LayoutParams(if (isTabletWide) 0 else fill, wrap, if (isTabletWide) 1f else 0f).apply {
                if (isTabletWide) marginStart = dp(10)
            })
            setOnClickListener { navigate(index) }
        }, 10)
    }
}

/** Tablet-only shell. Content remains native; the TV navigation and player are separate layouts. */
internal class TabletPage(private val activity: Activity, selected: Int, title: String, navigate: (Int) -> Unit) {
    val body = activity.column()
    val toolbar = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(activity.dp(20), activity.dp(10), activity.dp(20), activity.dp(10))
        minimumHeight = activity.dp(62)
    }
    val heading = activity.label(title, 24f).apply {
        setTypeface(typeface, Typeface.BOLD); maxLines = 2
    }
    private val nav = activity.column()

    init {
        toolbar.addView(heading, LinearLayout.LayoutParams(0, wrap, 1f))
        if (activity !is CatalogActivity) toolbar.addView(activity.cinemaButton("⌕") {
            activity.startActivity(Intent(activity, CatalogActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(OPEN_SECTION, 1).putExtra(OPEN_TABLET_SEARCH, true))
        }.apply { contentDescription = activity.getString(R.string.tablet_search); textSize = 24f },
            LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
        val root = LinearLayout(activity).apply { setBackgroundColor(SCREEN); fitsSystemWindows = true }
        root.addView(nav, LinearLayout.LayoutParams(activity.dp(activity.tabletRailWidth), fill))
        root.addView(activity.column().apply {
            addView(toolbar, LinearLayout.LayoutParams(fill, wrap))
            addView(body, LinearLayout.LayoutParams(fill, 0, 1f))
        }, LinearLayout.LayoutParams(0, fill, 1f))
        navigation(selected, navigate)
        activity.setContentView(root)
    }

    fun navigation(selected: Int, navigate: (Int) -> Unit) {
        nav.removeAllViews()
        nav.addView(activity.tabletNavigation(selected, navigate), LinearLayout.LayoutParams(fill, fill))
    }
}

internal fun Activity.tabletDestination(section: Int) {
    startActivity(Intent(this, CatalogActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(OPEN_SECTION, section))
}

internal class TabletTitlePane(activity: Activity, ref: TitleRef, posters: PosterLoader) {
    val actions = activity.column()
    val status = activity.column()
    val sourceInfo = activity.label("", 10f).apply { setTextColor(MUTED) }
    val factsPanel = TitleFactsPanel(activity)
    val sources = activity.label(ref.source.label, 12f).apply { setTextColor(ACCENT) }
    val scroll = ScrollView(activity)

    init { with(activity) {
        val page = TabletPage(this, 1, ref.name, ::tabletDestination)
        val columns = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), dp(16)) }
        val left = column()
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; background = surface(PANEL, 12); clipToOutline = true
        }
        left.addView(image, LinearLayout.LayoutParams(fill, dp(272)))
        posters.show(CatalogMetadata.entry(ref), image)
        left.append(label(ref.name, 24f).apply { setTypeface(typeface, Typeface.BOLD) })
        left.append(sources, 2)
        left.append(factsPanel.content, 4)
        left.append(sourceInfo, 2)
        left.append(status, 12)
        columns.addView(ScrollView(this).apply {
            isFillViewport = true; isVerticalScrollBarEnabled = false; addView(left)
            setOnScrollChangeListener { _, _, _, _, _ -> posters.updateVisible() }
        }, LinearLayout.LayoutParams(dp(220), fill).apply { marginEnd = dp(24) })
        scroll.isFillViewport = true
        scroll.addView(actions)
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> posters.updateVisible() }
        columns.addView(scroll, LinearLayout.LayoutParams(0, fill, 1f))
        page.body.addView(columns, LinearLayout.LayoutParams(fill, fill))
    } }
}
