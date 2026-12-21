package com.chuakaien.aether.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.chuakaien.aether.MainActivity
import com.chuakaien.aether.R
import com.chuakaien.aether.data.Station
import com.chuakaien.aether.data.StationRepository
import com.chuakaien.aether.data.StationScope
import com.chuakaien.aether.ui.ArtworkFrameStyle
import com.chuakaien.aether.ui.ArtworkFraming
import java.util.Locale
import kotlin.math.abs

/**
 * Lightweight native-View floating mini-player overlay designed for Android car head units
 * without split-screen (floats cleanly over Google Maps, Waze, or any navigation app).
 */
class FloatingOverlayController(
    private val context: Context,
    private val repository: StationRepository,
    private val onTogglePlayPause: () -> Unit,
    private val onSkipPrevious: () -> Unit,
    private val onSkipNext: () -> Unit,
    private val onToggleFavorite: (Station) -> Unit,
    private val onPlayStation: (Station, List<Station>) -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var rootContainer: FrameLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var cardRoot: LinearLayout? = null
    private var bubbleRoot: FrameLayout? = null

    // Card views
    private var statusBadge: TextView? = null
    private var speedContainer: LinearLayout? = null
    private var speedText: TextView? = null
    private var artView: ImageView? = null
    private var stationTitle: TextView? = null
    private var trackTitle: TextView? = null
    private var playPauseBtn: ImageButton? = null
    private var favBtn: ImageButton? = null
    private var listToggleBtn: ImageButton? = null
    private var drawerContainer: LinearLayout? = null
    private var drawerTabsRow: LinearLayout? = null
    private var drawerListContainer: LinearLayout? = null

    // Bubble views
    private var bubbleArt: ImageView? = null
    private var bubbleIcon: ImageView? = null

    private var isCollapsed = false
    private var isDrawerOpen = false
    private var drawerScope = StationScope.FAVORITES
    private var latestState = PlaybackUiState()
    private var latestFavorites: Set<String> = emptySet()

    val isShowing: Boolean
        get() = rootContainer != null

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun show(startCollapsed: Boolean = repository.getOverlayCollapsed()): Boolean {
        if (!canDrawOverlays()) return false
        if (rootContainer != null) {
            setCollapsed(startCollapsed)
            render(latestState, latestFavorites)
            return true
        }

        isCollapsed = startCollapsed
        isDrawerOpen = false

        val metrics = context.resources.displayMetrics
        val defaultX = dp(16)
        val defaultY = (metrics.heightPixels * 0.24f).toInt().coerceAtLeast(dp(48))
        val (savedX, savedY) = repository.getOverlayPosition(defaultX, defaultY)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX.coerceIn(0, (metrics.widthPixels - dp(64)).coerceAtLeast(0))
            y = savedY.coerceIn(0, (metrics.heightPixels - dp(64)).coerceAtLeast(0))
        }

        val container = FrameLayout(context)
        val card = buildCardView()
        val bubble = buildBubbleView()
        container.addView(card)
        container.addView(bubble)

        cardRoot = card
        bubbleRoot = bubble
        rootContainer = container
        layoutParams = params

        applyModeVisibility()
        render(latestState, latestFavorites)

        return try {
            windowManager.addView(container, params)
            true
        } catch (_: Exception) {
            clearRefs()
            false
        }
    }

    fun hide() {
        val view = rootContainer ?: return
        runCatching { windowManager.removeView(view) }
        clearRefs()
    }

    fun render(state: PlaybackUiState, favorites: Set<String>) {
        latestState = state
        latestFavorites = favorites
        if (rootContainer == null) return

        val station = state.station
        val isLive = state.status == PlaybackStatus.PLAYING
        val isFav = station != null && station.id in favorites

        // Card border subtly glows crimson when live
        cardRoot?.background = roundedRect(
            fillColor = COLOR_CARD_BG,
            strokeColor = if (isLive) COLOR_ACCENT_BORDER else COLOR_BORDER,
            strokeWidthPx = dp(1),
            radiusPx = dp(16).toFloat(),
        )

        // Status pill
        val (pillText, pillBg, pillFg) = when (state.status) {
            PlaybackStatus.PLAYING -> Triple("LIVE", COLOR_ACCENT_SOFT, COLOR_ACCENT_TEXT)
            PlaybackStatus.BUFFERING -> Triple("BUFFERING", 0x1AFFFFFF, COLOR_TEXT)
            PlaybackStatus.RECONNECTING -> Triple("RETRY", 0x26FFB340, COLOR_WARNING)
            PlaybackStatus.PAUSED -> Triple("PAUSED", 0x16FFFFFF, COLOR_MUTED)
            PlaybackStatus.ERROR -> Triple("OFFLINE", 0x26FF453A, COLOR_DANGER)
            PlaybackStatus.IDLE -> Triple("READY", 0x16FFFFFF, COLOR_MUTED)
        }
        statusBadge?.apply {
            text = pillText
            setTextColor(pillFg)
            background = roundedRect(pillBg, pillFg and 0x55FFFFFF, dp(1), dp(99).toFloat())
        }

        // Live network speed pill
        val kbs = state.streamKbs
        if (state.isActive && kbs != null) {
            speedContainer?.visibility = View.VISIBLE
            speedText?.text = String.format(Locale.US, "%.1f KB/s", kbs)
        } else {
            speedContainer?.visibility = View.GONE
        }

        // Sharp square album art or smart-framed station logo
        val bmp = state.displayArtworkBitmap
        val isLogo = state.isStationLogoFallback
        artView?.apply {
            if (bmp != null) {
                val style = ArtworkFraming.classify(bmp, isLogo)
                setImageBitmap(bmp)
                imageTintList = null
                when (style) {
                    ArtworkFrameStyle.FULL_BLEED_SQUARE -> {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setPadding(0, 0, 0, 0)
                        clipToOutline = false
                        outlineProvider = ViewOutlineProvider.BACKGROUND
                        background = roundedRect(COLOR_SURFACE, COLOR_BORDER, dp(1), 0f)
                    }
                    ArtworkFrameStyle.SQUIRCLE_CLIP -> {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setPadding(0, 0, 0, 0)
                        outlineProvider = object : ViewOutlineProvider() {
                            override fun getOutline(view: View, outline: Outline) {
                                outline.setRoundRect(0, 0, view.width, view.height, view.width * 0.22f)
                            }
                        }
                        clipToOutline = true
                        background = null
                    }
                    ArtworkFrameStyle.TRANSPARENT_FLOAT -> {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(0, 0, 0, 0)
                        clipToOutline = false
                        outlineProvider = ViewOutlineProvider.BACKGROUND
                        background = null
                    }
                    ArtworkFrameStyle.FITTED_BANNER -> {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        val p = dp(3)
                        setPadding(p, p, p, p)
                        clipToOutline = false
                        outlineProvider = ViewOutlineProvider.BACKGROUND
                        background = roundedRect(COLOR_SURFACE, COLOR_BORDER, dp(1), dp(8).toFloat())
                    }
                }
            } else {
                setImageResource(R.drawable.ic_radio_notification)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val p = dp(14)
                setPadding(p, p, p, p)
                clipToOutline = false
                outlineProvider = ViewOutlineProvider.BACKGROUND
                imageTintList = ColorStateList.valueOf(COLOR_ACCENT_TEXT)
                background = roundedRect(COLOR_ACCENT_SOFT, COLOR_ACCENT_BORDER, dp(1), 0f)
            }
        }

        // Bubble icon/art
        if (bmp != null) {
            bubbleArt?.setImageBitmap(bmp)
            bubbleArt?.visibility = View.VISIBLE
            bubbleIcon?.visibility = View.GONE
        } else {
            bubbleArt?.setImageDrawable(null)
            bubbleArt?.visibility = View.GONE
            bubbleIcon?.visibility = View.VISIBLE
        }

        stationTitle?.text = station?.name ?: "AetherRadio"
        val subtitle = when {
            state.errorMessage != null -> state.errorMessage
            !state.nowPlaying.isNullOrBlank() -> state.nowPlaying
            station != null -> "${station.location} • ${station.genre}"
            else -> "Tap stations list to tune in"
        }
        trackTitle?.apply {
            if (text.toString() != subtitle) {
                text = subtitle
                isSelected = true
            }
            setTextColor(
                when {
                    state.errorMessage != null -> COLOR_WARNING
                    !state.nowPlaying.isNullOrBlank() -> COLOR_ACCENT_TEXT
                    else -> COLOR_MUTED
                }
            )
        }

        playPauseBtn?.setImageResource(
            if (state.isActive) R.drawable.ic_overlay_pause else R.drawable.ic_overlay_play
        )

        favBtn?.apply {
            isEnabled = station != null
            setImageResource(if (isFav) R.drawable.ic_overlay_star else R.drawable.ic_overlay_star_outline)
            imageTintList = ColorStateList.valueOf(if (isFav) COLOR_ACCENT else COLOR_MUTED)
            background = roundedRect(
                fillColor = if (isFav) COLOR_ACCENT_SOFT else 0x14FFFFFF,
                strokeColor = if (isFav) COLOR_ACCENT_BORDER else 0x00000000,
                strokeWidthPx = dp(1),
                radiusPx = dp(7).toFloat(),
            )
        }

        if (isDrawerOpen) {
            rebuildDrawerStations()
        }
    }

    private fun setCollapsed(collapsed: Boolean) {
        if (isCollapsed == collapsed) return
        isCollapsed = collapsed
        if (collapsed) {
            isDrawerOpen = false
        }
        repository.saveOverlayCollapsed(collapsed)
        applyModeVisibility()
        clampAndUpdateLayout()
    }

    private fun applyModeVisibility() {
        cardRoot?.visibility = if (isCollapsed) View.GONE else View.VISIBLE
        bubbleRoot?.visibility = if (isCollapsed) View.VISIBLE else View.GONE
        drawerContainer?.visibility = if (!isCollapsed && isDrawerOpen) View.VISIBLE else View.GONE
        listToggleBtn?.background = roundedRect(
            fillColor = if (isDrawerOpen) COLOR_ACCENT_SOFT else 0x14FFFFFF,
            strokeColor = if (isDrawerOpen) COLOR_ACCENT_BORDER else 0x00000000,
            strokeWidthPx = dp(1),
            radiusPx = dp(8).toFloat(),
        )
        listToggleBtn?.imageTintList = ColorStateList.valueOf(
            if (isDrawerOpen) COLOR_ACCENT_TEXT else COLOR_TEXT
        )
    }

    private fun buildCardView(): LinearLayout {
        val cardWidth = dp(328)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(dp(10), dp(8), dp(10), dp(9))
            elevation = dp(12).toFloat()
            background = roundedRect(COLOR_CARD_BG, COLOR_BORDER, dp(1), dp(14).toFloat())
        }

        // Row 1: Ultra-compact Header / Drag Handle Bar
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(0, 0, 0, dp(6))
        }
        attachDragListener(header, onClick = null)

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginEnd = dp(5)
            }
            background = circleBg(COLOR_ACCENT)
        }
        val brand = TextView(context).apply {
            text = "Aether"
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(5)
            }
        }
        val status = TextView(context).apply {
            text = "READY"
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(5), dp(1), dp(5), dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(4)
            }
        }
        statusBadge = status

        val speedRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(1), dp(5), dp(1))
            background = roundedRect(0x16FFFFFF, 0x24FFFFFF, dp(1), dp(99).toFloat())
            visibility = View.GONE
        }
        val speedDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(4), dp(4)).apply {
                marginEnd = dp(4)
            }
            background = circleBg(COLOR_SUCCESS)
        }
        val speedLabel = TextView(context).apply {
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            typeface = Typeface.DEFAULT_BOLD
        }
        speedRow.addView(speedDot)
        speedRow.addView(speedLabel)
        speedContainer = speedRow
        speedText = speedLabel

        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val starBtn = smallHeaderButton(R.drawable.ic_overlay_star_outline, "Favorite") {
            latestState.station?.let(onToggleFavorite)
        }
        favBtn = starBtn

        val btnList = smallHeaderButton(R.drawable.ic_overlay_list, "Stations") {
            isDrawerOpen = !isDrawerOpen
            if (isDrawerOpen) rebuildDrawerStations()
            applyModeVisibility()
            clampAndUpdateLayout()
        }
        listToggleBtn = btnList

        val btnCollapse = smallHeaderButton(R.drawable.ic_overlay_collapse, "Minimize to bubble") {
            setCollapsed(true)
        }
        val btnOpen = smallHeaderButton(R.drawable.ic_overlay_open, "Open Aether") {
            openMainApp()
        }
        val btnClose = smallHeaderButton(R.drawable.ic_overlay_close, "Close overlay") {
            hide()
        }

        header.addView(dot)
        header.addView(brand)
        header.addView(status)
        header.addView(speedRow)
        header.addView(spacer)
        header.addView(starBtn)
        header.addView(btnList)
        header.addView(btnCollapse)
        header.addView(btnOpen)
        header.addView(btnClose)

        // Row 2: Compact Player Bar (Sharp 46dp Art + Station/Song + Inline Prev/Play/Next)
        val playerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        attachDragListener(playerRow, onClick = null)

        val art = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply {
                marginEnd = dp(9)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundedRect(COLOR_ACCENT_SOFT, COLOR_ACCENT_BORDER, dp(1), 0f)
        }
        artView = art

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        val stTitle = TextView(context).apply {
            text = "Aether"
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val trTitle = TextView(context).apply {
            text = "Tap stations list to tune in"
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(2)
            }
        }
        stationTitle = stTitle
        trackTitle = trTitle
        textCol.addView(stTitle)
        textCol.addView(trTitle)

        val prevBtn = transportButton(R.drawable.ic_overlay_prev, dp(32), dp(17), 0x18FFFFFF, COLOR_TEXT, "Previous") {
            onSkipPrevious()
        }
        val playBtn = transportButton(R.drawable.ic_overlay_play, dp(38), dp(21), Color.WHITE, COLOR_ON_LIGHT, "Play or Pause") {
            onTogglePlayPause()
        }
        playPauseBtn = playBtn
        val nextBtn = transportButton(R.drawable.ic_overlay_next, dp(32), dp(17), 0x18FFFFFF, COLOR_TEXT, "Next") {
            onSkipNext()
        }

        playerRow.addView(art)
        playerRow.addView(textCol)
        playerRow.addView(prevBtn, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(5) })
        playerRow.addView(playBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(5) })
        playerRow.addView(nextBtn, LinearLayout.LayoutParams(dp(32), dp(32)))

        // Expandable 1-Tap Station Picker Drawer
        val drawer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8)
            }
        }
        val divider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                bottomMargin = dp(7)
            }
            setBackgroundColor(COLOR_BORDER)
        }
        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(6)
            }
        }
        drawerTabsRow = tabsRow

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190))
            isVerticalScrollBarEnabled = true
        }
        val listBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        drawerListContainer = listBox
        scroll.addView(listBox)

        drawer.addView(divider)
        drawer.addView(tabsRow)
        drawer.addView(scroll)
        drawerContainer = drawer

        root.addView(header)
        root.addView(playerRow)
        root.addView(drawer)
        return root
    }

    private fun buildBubbleView(): FrameLayout {
        val size = dp(56)
        val bubble = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(size, size)
            elevation = dp(10).toFloat()
            background = roundedRect(COLOR_ACCENT, 0x55FFFFFF, dp(2), dp(14).toFloat())
            clipToOutline = true
        }

        val art = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        val icon = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
            setImageResource(R.drawable.ic_radio_notification)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
        }
        bubbleArt = art
        bubbleIcon = icon
        bubble.addView(art)
        bubble.addView(icon)

        attachDragListener(bubble, onClick = { setCollapsed(false) })
        return bubble
    }

    private fun rebuildDrawerStations() {
        val tabs = drawerTabsRow ?: return
        val listBox = drawerListContainer ?: return

        tabs.removeAllViews()
        val scopes = listOf(
            StationScope.FAVORITES to "Favorites",
            StationScope.TOP40 to "Top 40",
            StationScope.ALL to "All",
        )
        for ((scope, label) in scopes) {
            val selected = scope == drawerScope
            val tab = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextColor(if (selected) Color.WHITE else COLOR_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = roundedRect(
                    fillColor = if (selected) COLOR_ACCENT else 0x12FFFFFF,
                    strokeColor = if (selected) COLOR_ACCENT else COLOR_BORDER,
                    strokeWidthPx = dp(1),
                    radiusPx = dp(99).toFloat(),
                )
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    drawerScope = scope
                    rebuildDrawerStations()
                }
            }
            tabs.addView(tab)
        }

        listBox.removeAllViews()
        val all = repository.stations.value
        val favs = repository.favorites.value
        val stations = StationRepository.filterByScope(drawerScope, all, favs)
        val activeId = latestState.station?.id

        if (stations.isEmpty()) {
            val empty = TextView(context).apply {
                text = "No stations in this list yet."
                setTextColor(COLOR_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(24), dp(8), dp(24))
            }
            listBox.addView(empty)
            return
        }

        for (st in stations) {
            val isActive = st.id == activeId
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = roundedRect(
                    fillColor = if (isActive) COLOR_ACTIVE_CARD else 0x0CFFFFFF,
                    strokeColor = if (isActive) COLOR_ACCENT_BORDER else 0x14FFFFFF,
                    strokeWidthPx = dp(1),
                    radiusPx = dp(10).toFloat(),
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp(5)
                }
                setOnClickListener {
                    onPlayStation(st, stations)
                }
            }

            val nameView = TextView(context).apply {
                text = st.name
                setTextColor(if (isActive) COLOR_ACCENT_TEXT else COLOR_TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            val locView = TextView(context).apply {
                text = st.location
                setTextColor(COLOR_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(nameView)
            row.addView(locView)
            listBox.addView(row)
        }
    }

    private fun smallHeaderButton(iconRes: Int, description: String, onClick: () -> Unit): ImageButton {
        return ImageButton(context).apply {
            setImageResource(iconRes)
            contentDescription = description
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = ColorStateList.valueOf(COLOR_TEXT)
            background = roundedRect(0x14FFFFFF, 0x00000000, 0, dp(7).toFloat())
            val p = dp(4)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginStart = dp(3)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun transportButton(
        iconRes: Int,
        buttonSizePx: Int,
        iconSizePx: Int,
        bgColor: Int,
        tintColor: Int,
        description: String,
        onClick: () -> Unit,
    ): ImageButton {
        val pad = ((buttonSizePx - iconSizePx) / 2).coerceAtLeast(0)
        return ImageButton(context).apply {
            setImageResource(iconRes)
            contentDescription = description
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = ColorStateList.valueOf(tintColor)
            background = circleBg(bgColor)
            setPadding(pad, pad, pad, pad)
            setOnClickListener { onClick() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(target: View, onClick: (() -> Unit)?) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false

        target.setOnTouchListener { _, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            val root = rootContainer ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val metrics = context.resources.displayMetrics
                        val maxX = (metrics.widthPixels - root.width).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - root.height).coerceAtLeast(0)
                        params.x = (initialX + dx).coerceIn(0, maxX)
                        params.y = (initialY + dy).coerceIn(0, maxY)
                        runCatching { windowManager.updateViewLayout(root, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        repository.saveOverlayPosition(params.x, params.y)
                    } else {
                        onClick?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun clampAndUpdateLayout() {
        val root = rootContainer ?: return
        val params = layoutParams ?: return
        val metrics = context.resources.displayMetrics
        val approxW = if (isCollapsed) dp(56) else dp(336)
        params.x = params.x.coerceIn(0, (metrics.widthPixels - approxW).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (metrics.heightPixels - dp(80)).coerceAtLeast(0))
        runCatching { windowManager.updateViewLayout(root, params) }
    }

    private fun openMainApp() {
        hide()
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        runCatching { context.startActivity(intent) }
    }

    private fun clearRefs() {
        rootContainer = null
        layoutParams = null
        cardRoot = null
        bubbleRoot = null
        statusBadge = null
        speedContainer = null
        speedText = null
        artView = null
        stationTitle = null
        trackTitle = null
        playPauseBtn = null
        favBtn = null
        listToggleBtn = null
        drawerContainer = null
        drawerTabsRow = null
        drawerListContainer = null
        bubbleArt = null
        bubbleIcon = null
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics,
        ).toInt()

    private fun roundedRect(fillColor: Int, strokeColor: Int, strokeWidthPx: Int, radiusPx: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radiusPx
            if (strokeWidthPx > 0 && strokeColor != 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
    }

    private fun circleBg(fillColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
        }
    }

    companion object {
        private const val COLOR_CARD_BG = 0xF2111318.toInt()
        private const val COLOR_SURFACE = 0xFF1A1D24.toInt()
        private const val COLOR_ACTIVE_CARD = 0xFF15222C.toInt()
        private const val COLOR_BORDER = 0x22FFFFFF
        private const val COLOR_ACCENT = 0xFF38BDF8.toInt()
        private const val COLOR_ACCENT_SOFT = 0x2438BDF8
        private const val COLOR_ACCENT_BORDER = 0x6638BDF8
        private const val COLOR_ACCENT_TEXT = 0xFF7DD3FC.toInt()
        private const val COLOR_ON_LIGHT = 0xFF0B0C0F.toInt()
        private const val COLOR_TEXT = 0xFFF8FAFC.toInt()
        private const val COLOR_MUTED = 0xFF94A3B8.toInt()
        private const val COLOR_SUCCESS = 0xFF34D399.toInt()
        private const val COLOR_WARNING = 0xFFFBBF24.toInt()
        private const val COLOR_DANGER = 0xFFF87171.toInt()
    }
}
