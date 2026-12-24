package com.github.moritzhayden.deepseekstatus

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Instant
import java.time.ZoneId
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.ToolTipManager
import javax.swing.Timer

class DeepSeekStatusBarWidgetFactory : StatusBarWidgetFactory {
    override fun getId(): String = DeepSeekStatusBarWidget.WIDGET_ID

    override fun getDisplayName(): String = "DeepSeek Status"

    override fun isAvailable(project: Project): Boolean = true

    override fun isEnabledByDefault(): Boolean = true

    override fun canBeEnabledOn(statusBar: StatusBar): Boolean = true

    override fun createWidget(project: Project): StatusBarWidget = DeepSeekStatusBarWidget(project)

    override fun createWidget(project: Project, coroutineScope: CoroutineScope): StatusBarWidget =
        DeepSeekStatusBarWidget(project)

    override fun disposeWidget(widget: StatusBarWidget) {
        Disposer.dispose(widget)
    }
}

class DeepSeekStatusBarWidget(
    private val project: Project
) : CustomStatusBarWidget, Disposable {
    private val service: DeepSeekStatusService by lazy { service<DeepSeekStatusService>() }
    private var snapshot: StatusSnapshot = service.currentSnapshot()
    private val component = WidgetComponent()
    private var statusBar: StatusBar? = null
    private var disposed = false
    private var listenerAttached = false
    private var lastRequestedTransition: Instant? = null

    private val listener: (StatusSnapshot) -> Unit = { updated -> applySnapshot(updated) }

    private val timer = Timer(1000) { onTimerTick() }.apply {
        isRepeats = true
    }

    init {
        component.updateState(snapshot, Instant.now())
    }

    override fun ID(): String = WIDGET_ID

    override fun getComponent(): JComponent = component

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        if (!listenerAttached) {
            service.addListener(listener)
            listenerAttached = true
        }
        if (!timer.isRunning) timer.start()
        applySnapshot(service.currentSnapshot())
    }

    private fun applySnapshot(newSnapshot: StatusSnapshot) {
        if (disposed) return
        snapshot = newSnapshot
        component.updateState(newSnapshot, Instant.now())
        statusBar?.updateWidget(WIDGET_ID)
    }

    private fun onTimerTick() {
        if (disposed) return
        val now = Instant.now()
        val current = snapshot
        val nextTransition = current.pricing.nextTransition
        if (!now.isBefore(nextTransition) && lastRequestedTransition != nextTransition) {
            lastRequestedTransition = nextTransition
            service.requestStateRefresh()
        }
        component.updateState(current, now)
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        timer.stop()
        if (listenerAttached) {
            service.removeListener(listener)
            listenerAttached = false
        }
        ToolTipManager.sharedInstance().unregisterComponent(component)
        statusBar = null
    }

    private inner class WidgetComponent : JPanel(null) {
        private var period: RatePeriod = RatePeriod.OFF_PEAK
        private var now: Instant = Instant.now()
        private var countdownText: String = ""
        private var balanceText: String? = null
        private var nextLabel: String? = null
        private var hovered = false

        private val baseFont: Font = JBUI.CurrentTheme.StatusBar.font().deriveFont(Font.PLAIN)
        private val monoFont: Font = Font(Font.MONOSPACED, Font.PLAIN, baseFont.size.coerceAtLeast(10))
        private val dotSize: Int = JBUI.scale(8)
        private val dotRadius: Int = dotSize / 2
        private val dotGap: Int = JBUI.scale(6)
        private val separator = " · "

        init {
            isOpaque = false
            border = JBUI.Borders.empty(3, 8)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            accessibleContext.accessibleName = "DeepSeek Status"
            ToolTipManager.sharedInstance().registerComponent(this)
            addMouseListener(object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    repaint()
                }

                override fun mouseExited(e: MouseEvent) {
                    hovered = false
                    repaint()
                }

                override fun mouseClicked(e: MouseEvent) {
                    if (disposed || !SwingUtilities.isLeftMouseButton(e)) return
                    DeepSeekStatusPopup(service, project).show(this@WidgetComponent)
                }
            })
        }

        fun updateState(snapshot: StatusSnapshot, now: Instant) {
            this.now = now
            val pricing = snapshot.pricing
            period = pricing.period
            countdownText = StatusFormatting.formatTimer(
                pricing.nextTransition,
                now,
                snapshot.settings.showSeconds
            )
            balanceText = StatusFormatting.widgetBalanceText(snapshot)
            nextLabel = if (snapshot.settings.showNextTransition) {
                "→ ${pricing.nextPeriod.label}"
            } else {
                null
            }
            toolTipText = StatusFormatting.tooltipHtml(snapshot, ZoneId.systemDefault(), now)
            val target = computePreferredSize()
            if (preferredSize != target) {
                preferredSize = target
                revalidate()
            }
            repaint()
        }

        private fun computePreferredSize(): Dimension {
            val monoMetrics = getFontMetrics(monoFont)
            val baseMetrics = getFontMetrics(baseFont)
            val textHeight = maxOf(monoMetrics.height, baseMetrics.height, dotSize)
            var width = insets.left + insets.right + dotSize + dotGap + monoMetrics.stringWidth(countdownText)
            val separatorWidth = baseMetrics.stringWidth(separator)
            balanceText?.let { width += separatorWidth + baseMetrics.stringWidth(it) }
            nextLabel?.let { width += separatorWidth + baseMetrics.stringWidth(it) }
            return Dimension(width, insets.top + insets.bottom + textHeight)
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                StatusPaint.configure(g2)
                if (hovered) {
                    g2.color = JBUI.CurrentTheme.ActionButton.hoverBackground()
                    g2.fill(
                        StatusPaint.roundedShape(
                            0f,
                            0f,
                            width.toFloat(),
                            height.toFloat(),
                            JBUI.scale(6).toFloat()
                        )
                    )
                }

                val monoMetrics = getFontMetrics(monoFont)
                val baseMetrics = getFontMetrics(baseFont)
                val contentHeight = height - insets.top - insets.bottom
                val centerY = insets.top + contentHeight / 2

                var x = insets.left
                g2.color = StatusPalette.accent(period)
                g2.fillOval(x, centerY - dotRadius, dotSize, dotSize)
                x += dotSize + dotGap

                val monoBaseline = centerY - monoMetrics.height / 2 + monoMetrics.ascent
                StatusPaint.drawText(g2, countdownText, x, monoBaseline, monoFont, StatusPalette.textPrimary)
                x += monoMetrics.stringWidth(countdownText)

                val baseBaseline = centerY - baseMetrics.height / 2 + baseMetrics.ascent

                fun appendSegment(text: String) {
                    StatusPaint.drawText(g2, separator, x, baseBaseline, baseFont, StatusPalette.textSecondary)
                    x += baseMetrics.stringWidth(separator)
                    StatusPaint.drawText(g2, text, x, baseBaseline, baseFont, StatusPalette.textPrimary)
                    x += baseMetrics.stringWidth(text)
                }

                balanceText?.let { appendSegment(it) }
                nextLabel?.let { appendSegment(it) }
            } finally {
                g2.dispose()
            }
        }
    }

    companion object {
        const val WIDGET_ID = "DeepSeekStatusWidget"
    }
}
