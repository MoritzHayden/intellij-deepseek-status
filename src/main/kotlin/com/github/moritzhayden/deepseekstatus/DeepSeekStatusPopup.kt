package com.github.moritzhayden.deepseekstatus

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.util.ui.JBUI
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.roundToInt

private enum class ZoneMode { LOCAL, UTC }

private data class TimelineSegment(
    val period: RatePeriod,
    val startFraction: Double,
    val endFraction: Double
)

private data class WindowDefinition(
    val period: RatePeriod,
    val start: Instant,
    val end: Instant
)

class DeepSeekStatusPopup(
    private val service: DeepSeekStatusService,
    private val project: Project,
    private val onClosed: () -> Unit = {},
    private val onPopupHoverChanged: (Boolean) -> Unit = {}
) {
    private var activePopup: com.intellij.openapi.ui.popup.JBPopup? = null
    private var closedNotified = false

    val isOpen: Boolean
        get() = activePopup != null

    fun show(anchor: Component, requestFocus: Boolean = true) {
        if (activePopup != null) return
        val panel = DeepSeekPopupPanel(
            snapshotProvider = service::currentSnapshot,
            pricingAt = service::pricingAt,
            onRefreshRequested = service::refreshNow,
            onThemeModeChanged = service::updatePopupThemeMode
        )
        val popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(panel, panel)
            .setResizable(false)
            .setMovable(true)
            .setFocusable(requestFocus)
            .setRequestFocus(requestFocus)
            .setCancelOnClickOutside(true)
            .setCancelOnOtherWindowOpen(true)
            .setLocateWithinScreenBounds(true)
            .setShowBorder(true)
            .createPopup()
        activePopup = popup
        closedNotified = false

        val listener: (StatusSnapshot) -> Unit = { snapshot -> panel.applySnapshot(snapshot) }
        service.addListener(listener)
        popup.addListener(object : JBPopupListener {
            override fun onClosed(event: LightweightWindowEvent) {
                service.removeListener(listener)
                panel.dispose()
                if (activePopup === popup) activePopup = null
                if (!closedNotified) {
                    closedNotified = true
                    onClosed()
                }
            }
        })
        attachHoverTracking(panel)
        panel.onOpenSettings = {
            popup.closeOk(null)
            ApplicationManager.getApplication().invokeLater {
                if (!project.isDisposed) {
                    ShowSettingsUtil.getInstance()
                        .showSettingsDialog(project, DeepSeekSettingsConfigurable::class.java)
                }
            }
        }
        panel.applySnapshot(service.currentSnapshot())
        try {
            popup.showUnderneathOf(anchor)
            panel.start()
        } catch (e: Exception) {
            service.removeListener(listener)
            panel.dispose()
            if (activePopup === popup) activePopup = null
            throw e
        }
    }

    fun close() {
        activePopup?.closeOk(null)
    }

    private fun attachHoverTracking(panel: JComponent) {
        val listener = object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                onPopupHoverChanged(true)
            }

            override fun mouseMoved(e: MouseEvent) {
                onPopupHoverChanged(true)
            }

            override fun mouseDragged(e: MouseEvent) {
                onPopupHoverChanged(true)
            }

            override fun mouseExited(e: MouseEvent) {
                onPopupHoverChanged(false)
            }
        }

        fun install(component: Component) {
            component.addMouseListener(listener)
            component.addMouseMotionListener(listener)
            if (component is Container) {
                component.components.forEach(::install)
            }
        }
        install(panel)
    }
}

internal class DeepSeekPopupPanel(
    private val snapshotProvider: () -> StatusSnapshot,
    private val pricingAt: (Instant) -> PricingSnapshot,
    private val onRefreshRequested: () -> Unit,
    private val onThemeModeChanged: (PopupThemeMode) -> Unit = {}
) : JPanel(), Disposable {
    var onOpenSettings: (() -> Unit)? = null

    private val outerPadding = JBUI.scale(16)
    private val cardSpacing = JBUI.scale(12)
    private val contentWidth = JBUI.scale(440) - outerPadding * 2

    private var snapshot: StatusSnapshot = snapshotProvider()
    private var themeMode: PopupThemeMode = snapshot.settings.popupThemeMode
    private var palette: StatusPalette = StatusPalette.forMode(themeMode)
    private var now: Instant = Instant.now()
    private var zoneMode: ZoneMode = ZoneMode.LOCAL
    private var timelineSegments: List<TimelineSegment> = emptyList()
    private var timelineKey: String = ""
    private var cachedWindowKey: String = ""
    private var cachedWindowDefinitions: List<WindowDefinition> = emptyList()
    private var disposed = false
    private var lastRequestedTransition: Instant? = null

    private val heroCard = HeroCard { onRefreshRequested() }
    private val timelineCard = TimelineCard { useUtc -> selectZone(useUtc) }
    private val ratesCard = RatesCard()
    private val footerStrip = FooterStrip(
        onGearClick = { onOpenSettings?.invoke() },
        onThemeToggle = { toggleThemeMode() }
    )

    private val timer = Timer(1000) { onTick() }.apply {
        isRepeats = true
    }

    init {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = palette.background
        isOpaque = true
        isFocusable = true
        border = JBUI.Borders.empty(outerPadding)
        getAccessibleContext()?.accessibleName = "DeepSeek Status"

        addCard(heroCard, HERO_HEIGHT)
        add(Box.createVerticalStrut(cardSpacing))
        addCard(timelineCard, TIMELINE_HEIGHT)
        add(Box.createVerticalStrut(cardSpacing))
        addCard(ratesCard, RATES_HEIGHT)
        add(Box.createVerticalStrut(cardSpacing))
        addCard(footerStrip, FOOTER_HEIGHT)
    }

    private fun addCard(card: JComponent, logicalHeight: Int) {
        val size = Dimension(contentWidth, JBUI.scale(logicalHeight))
        card.preferredSize = size
        card.minimumSize = size
        card.maximumSize = size
        card.alignmentX = Component.LEFT_ALIGNMENT
        add(card)
    }

    fun start() {
        if (!timer.isRunning) timer.start()
    }

    fun applySnapshot(newSnapshot: StatusSnapshot) {
        if (disposed) return
        snapshot = newSnapshot
        now = Instant.now()
        val incomingTheme = newSnapshot.settings.popupThemeMode
        if (incomingTheme != themeMode) {
            themeMode = incomingTheme
            palette = StatusPalette.forMode(themeMode)
            background = palette.background
            repaint()
        }
        refreshCards()
    }

    private fun toggleThemeMode() {
        val next = when (themeMode) {
            PopupThemeMode.DARK -> PopupThemeMode.LIGHT
            PopupThemeMode.LIGHT -> PopupThemeMode.DARK
            PopupThemeMode.SYSTEM ->
                if (palette === StatusPalette.DARK) PopupThemeMode.LIGHT else PopupThemeMode.DARK
        }
        themeMode = next
        palette = StatusPalette.forMode(next)
        background = palette.background
        onThemeModeChanged(next)
        refreshCards()
        revalidate()
        repaint()
    }

    private fun onTick() {
        if (disposed) return
        now = Instant.now()
        val nextTransition = snapshot.pricing.nextTransition
        if (!now.isBefore(nextTransition) && lastRequestedTransition != nextTransition) {
            lastRequestedTransition = nextTransition
            onRefreshRequested()
        }
        refreshCards()
    }

    private fun selectZone(useUtc: Boolean) {
        val newMode = if (useUtc) ZoneMode.UTC else ZoneMode.LOCAL
        if (newMode == zoneMode) return
        zoneMode = newMode
        timelineKey = ""
        refreshCards()
    }

    private fun currentZone(): ZoneId =
        if (zoneMode == ZoneMode.UTC) ZoneOffset.UTC else ZoneId.systemDefault()

    private fun refreshCards() {
        if (disposed) return
        val zone = currentZone()
        val localDate = now.atZone(zone).toLocalDate()
        val holidayKey = "${snapshot.holidayStatus.year}|${snapshot.holidayStatus.source}|${snapshot.holidayStatus.fetchedAt}"
        val key = "$zone|$localDate|$holidayKey"
        if (key != timelineKey) {
            timelineKey = key
            timelineSegments = computeTimelineSegments(localDate, zone)
        }

        val utcNow = now.atOffset(ZoneOffset.UTC)
        val cycleDate = if (utcNow.toLocalTime().isBefore(LocalTime.of(1, 0))) {
            utcNow.toLocalDate().minusDays(1)
        } else {
            utcNow.toLocalDate()
        }
        val windowKey = "$cycleDate|$holidayKey"
        if (windowKey != cachedWindowKey) {
            cachedWindowKey = windowKey
            cachedWindowDefinitions = computeWindowDefinitions(cycleDate)
        }
        val rows = cachedWindowDefinitions.map { definition ->
            PriceWindowRow(
                period = definition.period,
                start = definition.start,
                end = definition.end,
                active = !now.isBefore(definition.start) && now.isBefore(definition.end)
            )
        }

        val dayFraction = now.atZone(zone).toLocalTime().let {
            (it.toSecondOfDay() + it.nano / 1_000_000_000.0) / 86_400.0
        }
        heroCard.update(snapshot, now, zone, palette)
        timelineCard.update(
            snapshot = snapshot,
            now = now,
            zone = zone,
            zoneMode = zoneMode,
            rows = rows,
            segments = timelineSegments,
            dayFraction = dayFraction,
            palette = palette
        )
        ratesCard.update(snapshot, now, zone, palette)
        footerStrip.update(snapshot, now, zone, palette, themeMode)
    }

    private fun computeWindowDefinitions(cycleDate: LocalDate): List<WindowDefinition> {
        fun utcInstant(date: LocalDate, hour: Int): Instant =
            date.atStartOfDay(ZoneOffset.UTC).plusHours(hour.toLong()).toInstant()

        val specs = listOf(
            Triple(utcInstant(cycleDate, 1), utcInstant(cycleDate, 4), RatePeriod.PEAK),
            Triple(utcInstant(cycleDate, 4), utcInstant(cycleDate, 6), RatePeriod.OFF_PEAK),
            Triple(utcInstant(cycleDate, 6), utcInstant(cycleDate, 10), RatePeriod.PEAK),
            Triple(utcInstant(cycleDate, 10), utcInstant(cycleDate.plusDays(1), 1), RatePeriod.OFF_PEAK)
        )
        return specs.map { (start, end, scheduled) ->
            val midpoint = start.plusMillis(Duration.between(start, end).toMillis() / 2)
            val effective = pricingAt(midpoint).period
            val period = if (effective == RatePeriod.OFF_PEAK) RatePeriod.OFF_PEAK else scheduled
            WindowDefinition(period, start, end)
        }
    }

    private fun computeTimelineSegments(day: LocalDate, zone: ZoneId): List<TimelineSegment> {
        val dayStart = day.atStartOfDay(zone).toInstant()
        val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
        val boundaries = sortedSetOf(dayStart, dayEnd)

        var utcDate = dayStart.atOffset(ZoneOffset.UTC).toLocalDate().minusDays(1)
        val lastUtcDate = dayEnd.atOffset(ZoneOffset.UTC).toLocalDate().plusDays(1)
        while (!utcDate.isAfter(lastUtcDate)) {
            for (hour in intArrayOf(1, 4, 6, 10)) {
                val instant = utcDate.atStartOfDay(ZoneOffset.UTC)
                    .plusHours(hour.toLong())
                    .toInstant()
                if (instant.isAfter(dayStart) && instant.isBefore(dayEnd)) {
                    boundaries.add(instant)
                }
            }
            utcDate = utcDate.plusDays(1)
        }

        fun fraction(instant: Instant): Double {
            if (!instant.isBefore(dayEnd)) return 1.0
            return instant.atZone(zone).toLocalTime().toSecondOfDay().toDouble() / 86_400.0
        }

        val sorted = boundaries.toList()
        val result = mutableListOf<TimelineSegment>()
        for (i in 0 until sorted.size - 1) {
            val start = sorted[i]
            val end = sorted[i + 1]
            if (!end.isAfter(start)) continue
            val midpoint = start.plusMillis(Duration.between(start, end).toMillis() / 2)
            val period = pricingAt(midpoint).period
            val startFraction = fraction(start)
            val endFraction = fraction(end)
            if (endFraction <= startFraction) continue
            if (result.isNotEmpty() &&
                result.last().period == period &&
                kotlin.math.abs(result.last().endFraction - startFraction) < 1e-6
            ) {
                result[result.lastIndex] = result.last().copy(endFraction = endFraction)
            } else {
                result += TimelineSegment(period, startFraction, endFraction)
            }
        }
        return result
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        timer.stop()
        onOpenSettings = null
    }

    companion object {
        private const val HERO_HEIGHT = 118
        private const val TIMELINE_HEIGHT = 224
        private const val RATES_HEIGHT = 166
        private const val FOOTER_HEIGHT = 24
    }
}

private class HeroCard(
    private val onRefresh: () -> Unit
) : JComponent() {
    private var snapshot: StatusSnapshot? = null
    private var now: Instant = Instant.now()
    private var zone: ZoneId = ZoneId.systemDefault()
    private var palette: StatusPalette = StatusPalette.DARK
    private var hoverRefresh = false
    private var refreshBounds: Rectangle? = null

    init {
        isOpaque = false
        val mouseHandler = object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) &&
                    refreshBounds?.contains(e.point) == true &&
                    snapshot?.apiKeyConfigured == true
                ) {
                    onRefresh()
                }
            }

            override fun mouseMoved(e: MouseEvent) {
                val hover = refreshBounds?.contains(e.point) == true && snapshot?.apiKeyConfigured == true
                if (hover != hoverRefresh) {
                    hoverRefresh = hover
                    cursor = Cursor.getPredefinedCursor(
                        if (hover) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR
                    )
                    repaint()
                }
            }

            override fun mouseExited(e: MouseEvent) {
                if (hoverRefresh) {
                    hoverRefresh = false
                    cursor = Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR)
                    repaint()
                }
            }
        }
        addMouseListener(mouseHandler)
        addMouseMotionListener(mouseHandler)
    }

    fun update(snapshot: StatusSnapshot, now: Instant, zone: ZoneId, palette: StatusPalette) {
        this.snapshot = snapshot
        this.now = now
        this.zone = zone
        this.palette = palette
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        val snap = snapshot ?: return
        val g2 = g.create() as Graphics2D
        try {
            StatusPaint.configure(g2)
            val pricing = snap.pricing
            val period = pricing.period
            val accent = palette.accent(period)
            StatusPaint.paintCard(
                g2,
                width,
                height,
                palette.heroBackground(period),
                accent,
                JBUI.scale(12)
            )

            val pad = JBUI.scale(14)
            val headerHeight = JBUI.scale(22)
            val headerCenterY = pad + headerHeight / 2

            val dotRadius = JBUI.scale(4)
            val dotCenterX = pad + dotRadius + JBUI.scale(2)
            StatusPaint.drawGlowDot(g2, dotCenterX, headerCenterY, dotRadius, accent)

            val pillHeight = JBUI.scale(20)
            val bannerFont = StatusFonts.sans(10, Font.BOLD)
            val bannerX = dotCenterX + dotRadius + JBUI.scale(8)
            StatusPaint.drawPill(
                text = StatusFormatting.periodBannerLabel(period),
                g = g2,
                x = bannerX,
                top = headerCenterY - pillHeight / 2,
                height = pillHeight,
                font = bannerFont,
                foreground = accent,
                background = StatusPaint.withAlpha(accent, 36),
                horizontalPadding = JBUI.scale(9),
                border = StatusPaint.withAlpha(accent, 80)
            )

            if (snap.apiKeyConfigured) {
                val iconSize = JBUI.scale(18)
                val iconX = width - pad - iconSize
                val iconY = headerCenterY - iconSize / 2
                refreshBounds = Rectangle(
                    iconX - JBUI.scale(2),
                    iconY - JBUI.scale(2),
                    iconSize + JBUI.scale(4),
                    iconSize + JBUI.scale(4)
                )
                if (hoverRefresh) {
                    g2.color = StatusPaint.withAlpha(palette.textPrimary, 26)
                    g2.fill(
                        StatusPaint.roundedShape(
                            refreshBounds!!.x.toFloat(),
                            refreshBounds!!.y.toFloat(),
                            refreshBounds!!.width.toFloat(),
                            refreshBounds!!.height.toFloat(),
                            JBUI.scale(6).toFloat()
                        )
                    )
                }
                val refreshIcon = AllIcons.Actions.Refresh
                refreshIcon.paintIcon(
                    this,
                    g2,
                    iconX + (iconSize - refreshIcon.iconWidth) / 2,
                    iconY + (iconSize - refreshIcon.iconHeight) / 2
                )

                val balanceText = StatusFormatting.balancePillText(snap)
                if (balanceText != null) {
                    val balanceFont = StatusFonts.sans(11, Font.BOLD)
                    g2.font = balanceFont
                    val balanceMetrics = g2.fontMetrics
                    val textWidth = balanceMetrics.stringWidth(balanceText)
                    val pillWidth = textWidth + JBUI.scale(18)
                    val pillX = iconX - JBUI.scale(6) - pillWidth
                    val balancePillHeight = JBUI.scale(22)
                    StatusPaint.drawPill(
                        g = g2,
                        text = balanceText,
                        x = pillX,
                        top = headerCenterY - balancePillHeight / 2,
                        height = balancePillHeight,
                        font = balanceFont,
                        foreground = palette.textPrimary,
                        background = palette.pillBackground,
                        horizontalPadding = JBUI.scale(9),
                        border = StatusPaint.withAlpha(palette.cardBorder, 180)
                    )
                }
            } else {
                refreshBounds = null
            }

            val countdownFont = StatusFonts.mono(28, Font.BOLD)
            g2.font = countdownFont
            val countdownMetrics = g2.fontMetrics
            val countdownTop = pad + headerHeight + JBUI.scale(8)
            val countdownBaseline = countdownTop + countdownMetrics.ascent
            val countdownText = StatusFormatting.formatTimer(pricing.nextTransition, now, showSeconds = true)
            StatusPaint.drawText(
                g2,
                countdownText,
                pad,
                countdownBaseline,
                countdownFont,
                palette.textPrimary
            )
            val countdownWidth = countdownMetrics.stringWidth(countdownText)

            val leftFont = StatusFonts.sans(12)
            StatusPaint.drawText(
                g2,
                "left",
                pad + countdownWidth + JBUI.scale(8),
                countdownBaseline,
                leftFont,
                palette.textSecondary
            )

            val nextFont = StatusFonts.sans(12)
            g2.font = nextFont
            val nextMetrics = g2.fontMetrics
            val nextTop = countdownTop + countdownMetrics.height + JBUI.scale(4)
            val nextBaseline = nextTop + nextMetrics.ascent
            val nextText = "→ ${pricing.nextPeriod.label} starts " +
                "${StatusFormatting.formatClock(pricing.nextTransition, zone)} " +
                StatusFormatting.shortZoneName(pricing.nextTransition, zone)
            StatusPaint.drawText(
                g2,
                nextText,
                pad,
                nextBaseline,
                nextFont,
                palette.textSecondary
            )
        } finally {
            g2.dispose()
        }
    }
}

private class TimelineCard(
    private val onZoneSelected: (Boolean) -> Unit
) : JComponent() {
    private var snapshot: StatusSnapshot? = null
    private var now: Instant = Instant.now()
    private var zone: ZoneId = ZoneId.systemDefault()
    private var palette: StatusPalette = StatusPalette.DARK
    private var zoneMode: ZoneMode = ZoneMode.LOCAL
    private var rows: List<PriceWindowRow> = emptyList()
    private var segments: List<TimelineSegment> = emptyList()
    private var dayFraction: Double = 0.0
    private var localBounds: Rectangle? = null
    private var utcBounds: Rectangle? = null
    private var hoverToggle = false

    init {
        isOpaque = false
        val mouseHandler = object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                when {
                    localBounds?.contains(e.point) == true -> onZoneSelected(false)
                    utcBounds?.contains(e.point) == true -> onZoneSelected(true)
                }
            }

            override fun mouseMoved(e: MouseEvent) {
                val hover = localBounds?.contains(e.point) == true || utcBounds?.contains(e.point) == true
                if (hover != hoverToggle) {
                    hoverToggle = hover
                    cursor = Cursor.getPredefinedCursor(
                        if (hover) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR
                    )
                    repaint()
                }
            }

            override fun mouseExited(e: MouseEvent) {
                if (hoverToggle) {
                    hoverToggle = false
                    cursor = Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR)
                    repaint()
                }
            }
        }
        addMouseListener(mouseHandler)
        addMouseMotionListener(mouseHandler)
    }

    fun update(
        snapshot: StatusSnapshot,
        now: Instant,
        zone: ZoneId,
        zoneMode: ZoneMode,
        rows: List<PriceWindowRow>,
        segments: List<TimelineSegment>,
        dayFraction: Double,
        palette: StatusPalette
    ) {
        this.snapshot = snapshot
        this.now = now
        this.zone = zone
        this.zoneMode = zoneMode
        this.rows = rows
        this.segments = segments
        this.dayFraction = dayFraction
        this.palette = palette
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        val snap = snapshot ?: return
        val g2 = g.create() as Graphics2D
        try {
            StatusPaint.configure(g2)
            StatusPaint.paintCard(
                g2,
                width,
                height,
                palette.cardSurface,
                palette.cardBorder,
                JBUI.scale(12)
            )

            val pad = JBUI.scale(14)
            val headerHeight = JBUI.scale(22)
            val headerTop = pad
            val titleFont = StatusFonts.sans(10, Font.BOLD)
            g2.font = titleFont
            val titleMetrics = g2.fontMetrics
            val titleBaseline = headerTop + (headerHeight - titleMetrics.height) / 2 + titleMetrics.ascent
            StatusPaint.drawText(
                g2,
                "PRICE WINDOWS · YOUR TIME",
                pad,
                titleBaseline,
                titleFont,
                palette.textSecondary
            )

            val toggleHeight = JBUI.scale(22)
            val toggleFont = StatusFonts.sans(10, Font.BOLD)
            g2.font = toggleFont
            val toggleMetrics = g2.fontMetrics
            val segmentPadding = JBUI.scale(10)
            val localText = "Local"
            val utcText = "UTC"
            val localWidth = toggleMetrics.stringWidth(localText) + segmentPadding * 2
            val utcWidth = toggleMetrics.stringWidth(utcText) + segmentPadding * 2
            val toggleWidth = localWidth + utcWidth
            val toggleX = width - pad - toggleWidth
            val toggleY = headerTop + (headerHeight - toggleHeight) / 2
            val toggleShape = StatusPaint.roundedShape(
                toggleX.toFloat(),
                toggleY.toFloat(),
                toggleWidth.toFloat(),
                toggleHeight.toFloat(),
                JBUI.scale(6).toFloat()
            )
            g2.color = palette.toggleBackground
            g2.fill(toggleShape)

            val localRect = Rectangle(toggleX, toggleY, localWidth, toggleHeight)
            val utcRect = Rectangle(toggleX + localWidth, toggleY, utcWidth, toggleHeight)
            localBounds = localRect
            utcBounds = utcRect
            val selectedRect = if (zoneMode == ZoneMode.LOCAL) localRect else utcRect
            g2.color = if (hoverToggle) {
                StatusPaint.withAlpha(palette.toggleSelected, 245)
            } else {
                palette.toggleSelected
            }
            g2.fill(
                StatusPaint.roundedShape(
                    selectedRect.x.toFloat() + 1f,
                    selectedRect.y.toFloat() + 1f,
                    selectedRect.width.toFloat() - 2f,
                    selectedRect.height.toFloat() - 2f,
                    JBUI.scale(5).toFloat()
                )
            )
            val toggleBaseline = toggleY + (toggleHeight - toggleMetrics.height) / 2 + toggleMetrics.ascent
            StatusPaint.drawText(
                g2,
                localText,
                localRect.x + (localRect.width - toggleMetrics.stringWidth(localText)) / 2,
                toggleBaseline,
                toggleFont,
                if (zoneMode == ZoneMode.LOCAL) palette.textPrimary else palette.textSecondary
            )
            StatusPaint.drawText(
                g2,
                utcText,
                utcRect.x + (utcRect.width - toggleMetrics.stringWidth(utcText)) / 2,
                toggleBaseline,
                toggleFont,
                if (zoneMode == ZoneMode.UTC) palette.textPrimary else palette.textSecondary
            )

            val zoneTop = headerTop + headerHeight + JBUI.scale(4)
            val zoneFont = StatusFonts.sans(11)
            g2.font = zoneFont
            val zoneMetrics = g2.fontMetrics
            val zoneBaseline = zoneTop + zoneMetrics.ascent
            StatusPaint.drawText(
                g2,
                StatusFormatting.zoneLabel(zone, now),
                pad,
                zoneBaseline,
                zoneFont,
                palette.textMuted
            )

            val rowsTop = zoneTop + zoneMetrics.height + JBUI.scale(8)
            val rowHeight = JBUI.scale(28)
            val innerX = pad
            val innerWidth = width - pad * 2
            val activeRowText = "now · ${
                StatusFormatting.formatCountdown(snap.pricing.nextTransition, now, includeSeconds = false)
            } left"

            rows.forEachIndexed { index, row ->
                val rowTop = rowsTop + index * rowHeight
                val rowBottom = rowTop + rowHeight - JBUI.scale(2)
                val rowCenterY = (rowTop + rowBottom) / 2
                if (row.active) {
                    g2.color = palette.activeRowBackground(row.period)
                    g2.fill(
                        StatusPaint.roundedShape(
                            innerX.toFloat(),
                            rowTop.toFloat(),
                            innerWidth.toFloat(),
                            (rowBottom - rowTop).toFloat(),
                            JBUI.scale(7).toFloat()
                        )
                    )
                    g2.color = StatusPaint.withAlpha(palette.accent(row.period), 90)
                    g2.stroke = BasicStroke(1f)
                    g2.draw(
                        StatusPaint.roundedShape(
                            innerX.toFloat() + 0.5f,
                            rowTop.toFloat() + 0.5f,
                            innerWidth.toFloat() - 1f,
                            (rowBottom - rowTop).toFloat() - 1f,
                            JBUI.scale(7).toFloat()
                        )
                    )
                }

                val dotRadius = JBUI.scale(3)
                g2.color = palette.accent(row.period)
                g2.fillOval(
                    innerX + JBUI.scale(10) - dotRadius,
                    rowCenterY - dotRadius,
                    dotRadius * 2,
                    dotRadius * 2
                )

                val periodFont = StatusFonts.sans(12, if (row.active) Font.BOLD else Font.PLAIN)
                g2.font = periodFont
                val periodMetrics = g2.fontMetrics
                val periodBaseline = rowCenterY - periodMetrics.height / 2 + periodMetrics.ascent
                StatusPaint.drawText(
                    g2,
                    StatusFormatting.periodTitle(row.period),
                    innerX + JBUI.scale(22),
                    periodBaseline,
                    periodFont,
                    palette.textPrimary
                )

                val rangeFont = StatusFonts.sans(11)
                g2.font = rangeFont
                val rangeMetrics = g2.fontMetrics
                val rangeBaseline = rowCenterY - rangeMetrics.height / 2 + rangeMetrics.ascent
                val rangeText = "${StatusFormatting.formatClock(row.start, zone)} – " +
                    StatusFormatting.formatClock(row.end, zone)
                StatusPaint.drawText(
                    g2,
                    rangeText,
                    innerX + JBUI.scale(94),
                    rangeBaseline,
                    rangeFont,
                    palette.textSecondary
                )

                if (row.active) {
                    val activeFont = StatusFonts.sans(10, Font.BOLD)
                    g2.font = activeFont
                    val activeMetrics = g2.fontMetrics
                    val textX = innerX + innerWidth - JBUI.scale(10) - activeMetrics.stringWidth(activeRowText)
                    StatusPaint.drawText(
                        g2,
                        activeRowText,
                        textX,
                        rowCenterY - activeMetrics.height / 2 + activeMetrics.ascent,
                        activeFont,
                        palette.accent(row.period)
                    )
                } else {
                    val durationFont = StatusFonts.sans(10)
                    g2.font = durationFont
                    val durationMetrics = g2.fontMetrics
                    val durationText = StatusFormatting.formatDurationShort(Duration.between(row.start, row.end))
                    val textX = innerX + innerWidth - JBUI.scale(10) - durationMetrics.stringWidth(durationText)
                    StatusPaint.drawText(
                        g2,
                        durationText,
                        textX,
                        rowCenterY - durationMetrics.height / 2 + durationMetrics.ascent,
                        durationFont,
                        palette.textMuted
                    )
                }
            }

            val timelineTop = rowsTop + rowHeight * 4 + JBUI.scale(8)
            val barX = pad
            val barWidth = width - pad * 2
            val barHeight = JBUI.scale(8)
            val barShape = StatusPaint.roundedShape(
                barX.toFloat(),
                timelineTop.toFloat(),
                barWidth.toFloat(),
                barHeight.toFloat(),
                barHeight.toFloat()
            )
            g2.color = palette.timelineTrack
            g2.fill(barShape)
            val oldClip = g2.clip
            g2.clip(barShape)
            for (segment in segments) {
                g2.color = palette.accent(segment.period)
                val x1 = barX + (segment.startFraction.coerceIn(0.0, 1.0) * barWidth).roundToInt()
                val x2 = barX + (segment.endFraction.coerceIn(0.0, 1.0) * barWidth).roundToInt()
                g2.fillRect(x1, timelineTop, (x2 - x1).coerceAtLeast(1), barHeight)
            }
            g2.clip = oldClip

            val labelFont = StatusFonts.sans(9)
            g2.font = labelFont
            val labelMetrics = g2.fontMetrics
            val labelsTop = timelineTop + barHeight + JBUI.scale(6)
            val tickLabels = listOf(
                0.0 to "00",
                0.25 to "06",
                0.5 to "12",
                0.75 to "18",
                1.0 to "24"
            )
            for ((fraction, label) in tickLabels) {
                val labelWidth = labelMetrics.stringWidth(label)
                val x = when {
                    fraction == 0.0 -> barX
                    fraction == 1.0 -> barX + barWidth - labelWidth
                    else -> barX + (fraction * barWidth).roundToInt() - labelWidth / 2
                }
                StatusPaint.drawText(
                    g2,
                    label,
                    x,
                    labelsTop + labelMetrics.ascent,
                    labelFont,
                    palette.textMuted
                )
            }

            val needleX = barX + (dayFraction.coerceIn(0.0, 1.0) * barWidth).roundToInt()
            val needleTop = timelineTop - JBUI.scale(3)
            val needleBottom = timelineTop + barHeight + JBUI.scale(3)
            g2.stroke = BasicStroke(JBUI.scale(2).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g2.color = StatusPaint.withAlpha(Color.BLACK, 90)
            g2.drawLine(needleX + 1, needleTop, needleX + 1, needleBottom)
            g2.color = palette.timelineNeedle
            g2.drawLine(needleX, needleTop, needleX, needleBottom)
        } finally {
            g2.dispose()
        }
    }
}

private class RatesCard : JComponent() {
    private var snapshot: StatusSnapshot? = null
    private var now: Instant = Instant.now()
    private var zone: ZoneId = ZoneId.systemDefault()
    private var palette: StatusPalette = StatusPalette.DARK

    init {
        isOpaque = false
    }

    fun update(snapshot: StatusSnapshot, now: Instant, zone: ZoneId, palette: StatusPalette) {
        this.snapshot = snapshot
        this.now = now
        this.zone = zone
        this.palette = palette
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        val snap = snapshot ?: return
        val g2 = g.create() as Graphics2D
        try {
            StatusPaint.configure(g2)
            val pricing = snap.pricing
            val period = pricing.period
            val accent = palette.accent(period)
            StatusPaint.paintCard(
                g2,
                width,
                height,
                palette.cardSurface,
                palette.cardBorder,
                JBUI.scale(12)
            )

            val pad = JBUI.scale(14)
            val innerX = pad
            val innerWidth = width - pad * 2

            val headerFont = StatusFonts.sans(10, Font.BOLD)
            g2.font = headerFont
            val headerMetrics = g2.fontMetrics
            val headerCenterY = pad + headerMetrics.height / 2
            val dotRadius = JBUI.scale(4)
            StatusPaint.drawGlowDot(g2, innerX + dotRadius, headerCenterY, dotRadius, accent)
            StatusPaint.drawText(
                g2,
                "PAYING NOW · ${StatusFormatting.periodUppercase(period)}",
                innerX + dotRadius * 2 + JBUI.scale(8),
                headerCenterY - headerMetrics.height / 2 + headerMetrics.ascent,
                headerFont,
                accent
            )

            val unitFont = StatusFonts.sans(9)
            g2.font = unitFont
            val unitMetrics = g2.fontMetrics
            val unitText = "USD / 1M tokens"
            StatusPaint.drawText(
                g2,
                unitText,
                innerX + innerWidth - unitMetrics.stringWidth(unitText),
                headerCenterY - unitMetrics.height / 2 + unitMetrics.ascent,
                unitFont,
                palette.textMuted
            )

            var y = pad + headerMetrics.height + JBUI.scale(10)
            val modelGap = JBUI.scale(12)
            val columnWidth = (innerWidth - modelGap) / 2
            val titleFont = StatusFonts.sans(12, Font.BOLD)
            val subtitleFont = StatusFonts.sans(9)
            val labelFont = StatusFonts.sans(8, Font.BOLD)
            val valueFont = StatusFonts.mono(13, Font.BOLD)
            val upcomingValueFont = StatusFonts.mono(12)
            val upcomingLabelFont = StatusFonts.sans(9, Font.BOLD)
            val titleFontMetrics = getFontMetrics(titleFont)
            val subtitleFontMetrics = getFontMetrics(subtitleFont)
            val labelFontMetrics = getFontMetrics(labelFont)
            val valueFontMetrics = getFontMetrics(valueFont)
            val upcomingLabelMetrics = getFontMetrics(upcomingLabelFont)
            val upcomingValueMetrics = getFontMetrics(upcomingValueFont)

            val modelHeaderTop = y
            val models = pricing.models
            val displayNames = mapOf(
                "deepseek-flash" to "DeepSeek V4.1 Flash",
                "deepseek-v4-pro" to "DeepSeek V4 Pro"
            )

            models.forEachIndexed { modelIndex, model ->
                val columnX = innerX + modelIndex * (columnWidth + modelGap)
                val titleBaseline = y + titleFontMetrics.ascent
                StatusPaint.drawText(
                    g2,
                    displayNames[model.id] ?: model.displayName,
                    columnX,
                    titleBaseline,
                    titleFont,
                    palette.textPrimary
                )
                StatusPaint.drawText(
                    g2,
                    model.id,
                    columnX,
                    y + titleFontMetrics.height + subtitleFontMetrics.ascent,
                    subtitleFont,
                    palette.textMuted
                )
            }
            y += titleFontMetrics.height + subtitleFontMetrics.height + JBUI.scale(6)

            val labelBaseline = y + labelFontMetrics.ascent
            val valueBaseline = y + labelFontMetrics.height + JBUI.scale(2) + valueFontMetrics.ascent
            val subLabels = listOf("INPUT", "CACHED", "OUTPUT")

            models.forEachIndexed { modelIndex, model ->
                val columnX = innerX + modelIndex * (columnWidth + modelGap)
                val rates = model.ratesFor(period)
                val values = listOf(
                    StatusFormatting.formatUsdRate(rates.inputCacheMiss),
                    StatusFormatting.formatUsdRate(rates.inputCacheHit),
                    StatusFormatting.formatUsdRate(rates.output)
                )
                for (subIndex in 0 until 3) {
                    val subX = columnX + (columnWidth * subIndex) / 3
                    StatusPaint.drawText(
                        g2,
                        subLabels[subIndex],
                        subX,
                        labelBaseline,
                        labelFont,
                        palette.textMuted
                    )
                    StatusPaint.drawText(
                        g2,
                        values[subIndex],
                        subX,
                        valueBaseline,
                        valueFont,
                        palette.textPrimary
                    )
                }
            }

            val dividerX = innerX + columnWidth + modelGap / 2
            val dividerTop = modelHeaderTop
            val dividerBottom = y + labelFontMetrics.height + JBUI.scale(2) + valueFontMetrics.height
            g2.color = palette.divider
            g2.fillRect(dividerX, dividerTop, 1, dividerBottom - dividerTop)

            y = dividerBottom + JBUI.scale(8)
            g2.color = palette.divider
            g2.fillRect(innerX, y, innerWidth, JBUI.scale(1))
            y += JBUI.scale(1) + JBUI.scale(8)

            val upcomingLabel = "FROM ${StatusFormatting.formatClock(pricing.nextTransition, zone)} · " +
                StatusFormatting.periodUppercase(pricing.nextPeriod)
            StatusPaint.drawText(
                g2,
                upcomingLabel,
                innerX,
                y + upcomingLabelMetrics.ascent,
                upcomingLabelFont,
                palette.textSecondary
            )
            y += upcomingLabelMetrics.height + JBUI.scale(3)

            val upcomingBaseline = y + upcomingValueMetrics.ascent
            val nextPeriod = pricing.nextPeriod
            models.forEachIndexed { modelIndex, model ->
                val columnX = innerX + modelIndex * (columnWidth + modelGap)
                val rates = model.ratesFor(nextPeriod)
                val values = listOf(
                    StatusFormatting.formatUsdRate(rates.inputCacheMiss),
                    StatusFormatting.formatUsdRate(rates.inputCacheHit),
                    StatusFormatting.formatUsdRate(rates.output)
                )
                for (subIndex in 0 until 3) {
                    val subX = columnX + (columnWidth * subIndex) / 3
                    StatusPaint.drawText(
                        g2,
                        values[subIndex],
                        subX,
                        upcomingBaseline,
                        upcomingValueFont,
                        palette.textSecondary
                    )
                }
            }
        } finally {
            g2.dispose()
        }
    }
}

private class FooterStrip(
    private val onGearClick: () -> Unit,
    private val onThemeToggle: () -> Unit
) : JComponent() {
    private var snapshot: StatusSnapshot? = null
    private var now: Instant = Instant.now()
    private var zone: ZoneId = ZoneId.systemDefault()
    private var palette: StatusPalette = StatusPalette.DARK
    private var themeMode: PopupThemeMode = PopupThemeMode.DARK
    private var hoverGear = false
    private var hoverTheme = false
    private var gearBounds: Rectangle? = null
    private var themeBounds: Rectangle? = null

    init {
        isOpaque = false
        val mouseHandler = object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                when {
                    themeBounds?.contains(e.point) == true -> onThemeToggle()
                    gearBounds?.contains(e.point) == true -> onGearClick()
                }
            }

            override fun mouseMoved(e: MouseEvent) {
                val overTheme = themeBounds?.contains(e.point) == true
                val overGear = gearBounds?.contains(e.point) == true
                if (overTheme != hoverTheme || overGear != hoverGear) {
                    hoverTheme = overTheme
                    hoverGear = overGear
                    val hover = overTheme || overGear
                    cursor = Cursor.getPredefinedCursor(
                        if (hover) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR
                    )
                    repaint()
                }
            }

            override fun mouseExited(e: MouseEvent) {
                if (hoverGear || hoverTheme) {
                    hoverGear = false
                    hoverTheme = false
                    cursor = Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR)
                    repaint()
                }
            }
        }
        addMouseListener(mouseHandler)
        addMouseMotionListener(mouseHandler)
    }

    fun update(
        snapshot: StatusSnapshot,
        now: Instant,
        zone: ZoneId,
        palette: StatusPalette,
        themeMode: PopupThemeMode
    ) {
        this.snapshot = snapshot
        this.now = now
        this.zone = zone
        this.palette = palette
        this.themeMode = themeMode
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        val snap = snapshot ?: return
        val g2 = g.create() as Graphics2D
        try {
            StatusPaint.configure(g2)
            val font = StatusFonts.sans(10)
            g2.font = font
            val metrics = g2.fontMetrics
            val centerY = height / 2
            val baseline = centerY - metrics.height / 2 + metrics.ascent

            val holidayLabel = StatusFormatting.holidaySourceLabel(snap.holidayStatus)
            val syncInstant = StatusFormatting.balanceSyncTimestamp(snap)
            val syncLabel = when {
                snap.balanceFetchInProgress -> "Balance syncing…"
                syncInstant != null -> "Balance synced ${StatusFormatting.formatClock(syncInstant, zone)}"
                else -> "Balance not synced"
            }
            StatusPaint.drawText(
                g2,
                "$holidayLabel  ·  $syncLabel",
                JBUI.scale(4),
                baseline,
                font,
                palette.textMuted
            )

            val icon = AllIcons.General.GearPlain
            val iconBox = JBUI.scale(20)
            val gearX = width - JBUI.scale(4) - iconBox
            val gearY = centerY - iconBox / 2
            val themeX = gearX - iconBox - JBUI.scale(2)
            gearBounds = Rectangle(gearX, gearY, iconBox, iconBox)
            themeBounds = Rectangle(themeX, gearY, iconBox, iconBox)
            if (hoverGear) {
                g2.color = StatusPaint.withAlpha(palette.textPrimary, 26)
                g2.fill(
                    StatusPaint.roundedShape(
                        gearX.toFloat(),
                        gearY.toFloat(),
                        iconBox.toFloat(),
                        iconBox.toFloat(),
                        JBUI.scale(6).toFloat()
                    )
                )
            }
            icon.paintIcon(
                this,
                g2,
                gearX + (iconBox - icon.iconWidth) / 2,
                gearY + (iconBox - icon.iconHeight) / 2
            )

            if (hoverTheme) {
                g2.color = StatusPaint.withAlpha(palette.textPrimary, 26)
                g2.fill(
                    StatusPaint.roundedShape(
                        themeX.toFloat(),
                        gearY.toFloat(),
                        iconBox.toFloat(),
                        iconBox.toFloat(),
                        JBUI.scale(6).toFloat()
                    )
                )
            }
            val darkActive = themeMode == PopupThemeMode.DARK ||
                (themeMode == PopupThemeMode.SYSTEM && palette === StatusPalette.DARK)
            val glyph = if (darkActive) "☀" else "🌙"
            val glyphFont = StatusFonts.sans(12)
            g2.font = glyphFont
            val glyphMetrics = g2.fontMetrics
            val glyphX = themeX + (iconBox - glyphMetrics.stringWidth(glyph)) / 2
            val glyphBaseline = centerY - glyphMetrics.height / 2 + glyphMetrics.ascent
            StatusPaint.drawText(
                g2,
                glyph,
                glyphX,
                glyphBaseline,
                glyphFont,
                if (hoverTheme) palette.textPrimary else palette.textSecondary
            )
        } finally {
            g2.dispose()
        }
    }
}
