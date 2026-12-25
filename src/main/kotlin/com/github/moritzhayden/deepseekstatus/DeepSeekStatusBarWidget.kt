package com.github.moritzhayden.deepseekstatus

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Instant
import java.time.ZoneId
import javax.swing.Icon
import javax.swing.JComponent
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

/**
 * Crisp status dot used as the leading icon of the status bar label.
 * The icon canvas is 10px (scaled) and the filled circle is 8px (scaled), centered.
 */
internal class StatusDotIcon(val color: Color) : Icon {
    private val iconSize: Int = JBUI.scale(10)
    private val dotSize: Int = JBUI.scale(8)

    override fun getIconWidth(): Int = iconSize

    override fun getIconHeight(): Int = iconSize

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        try {
            StatusPaint.configure(g2)
            g2.color = color
            val offset = (iconSize - dotSize) / 2
            g2.fillOval(x + offset, y + offset, dotSize, dotSize)
        } finally {
            g2.dispose()
        }
    }

    companion object {
        const val OFF_PEAK_COLOR: Int = 0x3FB950
        const val PEAK_COLOR: Int = 0xF85149

        private val offPeak: StatusDotIcon by lazy { StatusDotIcon(Color(OFF_PEAK_COLOR)) }
        private val peak: StatusDotIcon by lazy { StatusDotIcon(Color(PEAK_COLOR)) }

        fun forPeriod(period: RatePeriod): StatusDotIcon =
            if (period == RatePeriod.PEAK) peak else offPeak
    }
}

class DeepSeekStatusBarWidget internal constructor(
    private val project: Project?,
    private val serviceProvider: () -> DeepSeekStatusService,
    private val clock: () -> Instant
) : CustomStatusBarWidget, Disposable {
    constructor(project: Project) : this(
        project = project,
        serviceProvider = { service<DeepSeekStatusService>() },
        clock = { Instant.now() }
    )

    private val log = Logger.getInstance(DeepSeekStatusBarWidget::class.java)
    private val service: DeepSeekStatusService by lazy { serviceProvider() }
    private val component = WidgetLabel()
    private var snapshot: StatusSnapshot? = null
    private var statusBar: StatusBar? = null
    private var disposed = false
    private var listenerAttached = false
    private var lastRequestedTransition: Instant? = null

    private var popup: DeepSeekStatusPopup? = null
    private var popupPinned = false
    private var popupVisible = false
    private var widgetHovered = false
    private var popupHovered = false

    private val listener: (StatusSnapshot) -> Unit = { updated -> applySnapshot(updated) }

    private val timer = Timer(1000) { onTimerTick() }.apply {
        isRepeats = true
    }

    private val hoverOpenTimer = Timer(HOVER_OPEN_DELAY_MS) {
        if (!disposed && widgetHovered && !popupVisible) {
            showPopup(pinned = false)
        }
    }.apply {
        isRepeats = false
    }

    private val closeGraceTimer = Timer(CLOSE_GRACE_MS) {
        if (!disposed && popupVisible && !popupPinned && !widgetHovered && !popupHovered) {
            closePopup()
        }
    }.apply {
        isRepeats = false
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

    internal fun applySnapshot(newSnapshot: StatusSnapshot) {
        if (disposed) return
        snapshot = newSnapshot
        runOnEdt {
            if (disposed) return@runOnEdt
            component.updateState(newSnapshot, clock())
            statusBar?.updateWidget(WIDGET_ID)
        }
    }

    private fun runOnEdt(action: () -> Unit) {
        val app = ApplicationManager.getApplication()
        if (app != null && !app.isDisposed && !app.isDispatchThread) {
            app.invokeLater(action)
        } else if (SwingUtilities.isEventDispatchThread()) {
            action()
        } else {
            SwingUtilities.invokeLater(action)
        }
    }

    private fun onTimerTick() {
        if (disposed) return
        val now = clock()
        val current = snapshot ?: return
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
        hoverOpenTimer.stop()
        closeGraceTimer.stop()
        popupPinned = false
        popupVisible = false
        popupHovered = false
        widgetHovered = false
        popup?.close()
        popup = null
        if (listenerAttached) {
            service.removeListener(listener)
            listenerAttached = false
        }
        ToolTipManager.sharedInstance().unregisterComponent(component)
        statusBar = null
    }

    private fun onWidgetEntered() {
        if (disposed) return
        widgetHovered = true
        closeGraceTimer.stop()
        if (!popupVisible && !popupPinned) {
            hoverOpenTimer.restart()
        }
    }

    private fun onWidgetExited() {
        widgetHovered = false
        hoverOpenTimer.stop()
        scheduleCloseGraceIfNeeded()
    }

    private fun onPopupHover(hovered: Boolean) {
        if (disposed) return
        popupHovered = hovered
        if (hovered) {
            closeGraceTimer.stop()
        } else {
            scheduleCloseGraceIfNeeded()
        }
    }

    private fun scheduleCloseGraceIfNeeded() {
        if (popupVisible && !popupPinned && !widgetHovered && !popupHovered) {
            closeGraceTimer.restart()
        } else {
            closeGraceTimer.stop()
        }
    }

    private fun onPopupClosed() {
        popup = null
        popupVisible = false
        popupPinned = false
        popupHovered = false
        hoverOpenTimer.stop()
        closeGraceTimer.stop()
    }

    private fun togglePopup() {
        if (disposed) return
        hoverOpenTimer.stop()
        closeGraceTimer.stop()
        if (popup?.isOpen == true) {
            closePopup()
        } else {
            showPopup(pinned = true)
        }
    }

    private fun showPopup(pinned: Boolean) {
        if (disposed) return
        hoverOpenTimer.stop()
        closeGraceTimer.stop()
        val currentProject = project ?: return
        if (popup?.isOpen == true) {
            if (pinned) {
                popupPinned = true
                closeGraceTimer.stop()
            }
            return
        }
        popupPinned = pinned
        popupHovered = false
        val created = DeepSeekStatusPopup(
            service = service,
            project = currentProject,
            onClosed = { onPopupClosed() },
            onPopupHoverChanged = { hovered -> onPopupHover(hovered) }
        )
        popup = created
        try {
            created.show(component, requestFocus = pinned)
            popupVisible = created.isOpen
        } catch (e: Exception) {
            popup = null
            popupVisible = false
            popupPinned = false
            log.warn("Failed to show DeepSeek status popup", e)
        }
    }

    private fun closePopup() {
        hoverOpenTimer.stop()
        closeGraceTimer.stop()
        val current = popup
        popupPinned = false
        current?.close()
        if (current == null || !current.isOpen) {
            onPopupClosed()
        }
    }

    private inner class WidgetLabel : JBLabel(PLACEHOLDER_TEXT) {
        init {
            icon = StatusDotIcon.forPeriod(RatePeriod.OFF_PEAK)
            iconTextGap = JBUI.scale(6)
            font = JBUI.Fonts.smallFont()
            border = JBUI.Borders.empty(0, 6)
            isOpaque = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            name = "DeepSeek Status"
            getAccessibleContext()?.accessibleName = "DeepSeek Status"
            ToolTipManager.sharedInstance().registerComponent(this)
            addMouseListener(object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    onWidgetEntered()
                }

                override fun mouseExited(e: MouseEvent) {
                    onWidgetExited()
                }

                override fun mouseClicked(e: MouseEvent) {
                    if (disposed || !SwingUtilities.isLeftMouseButton(e)) return
                    togglePopup()
                }
            })
        }

        override fun getMinimumSize(): Dimension = preferredSize

        fun updateState(snapshot: StatusSnapshot, now: Instant) {
            val pricing = snapshot.pricing
            val zone = ZoneId.systemDefault()
            val statusText = StatusFormatting.statusBarText(snapshot, zone, now)
            if (text != statusText) {
                text = statusText
            }
            val targetIcon = StatusDotIcon.forPeriod(pricing.period)
            if (icon !== targetIcon) {
                icon = targetIcon
            }
            toolTipText = StatusFormatting.widgetTooltipText(snapshot, zone, now)
            revalidate()
            repaint()
        }
    }

    companion object {
        const val WIDGET_ID = "DeepSeekStatusWidget"
        private const val PLACEHOLDER_TEXT = "--:--:--"
        private const val HOVER_OPEN_DELAY_MS = 350
        private const val CLOSE_GRACE_MS = 300
    }
}
