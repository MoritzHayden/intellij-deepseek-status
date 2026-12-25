package com.github.moritzhayden.deepseekstatus

import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.time.Instant
import java.time.ZoneId
import javax.swing.SwingUtilities

class StatusBarWidgetTest {
    @Test
    fun `widget component renders non-empty immediately on instantiation`() {
        onEdt {
            val widget = DeepSeekStatusBarWidget(
                project = null,
                serviceProvider = { error("service must not be accessed during construction") },
                clock = { Instant.parse("2026-01-05T00:30:00Z") }
            )
            try {
                val component = widget.getComponent()
                val label = assertInstanceOf(JBLabel::class.java, component)
                assertTrue(label.text.isNotBlank(), "initial label text must not be empty")
                assertEquals("--:--:--", label.text)
                assertNotNull(label.icon, "initial label icon must be set")
                assertEquals(JBUI.scale(10), label.icon.iconWidth)
                assertEquals(JBUI.scale(10), label.icon.iconHeight)
                assertEquals(JBUI.scale(6), label.iconTextGap)
                assertEquals(JBUI.scale(6), label.border.getBorderInsets(label).left)
                assertEquals(JBUI.scale(6), label.border.getBorderInsets(label).right)
                assertTrue(component.preferredSize.width > 0, "preferred width must be positive")
                assertTrue(component.preferredSize.height > 0, "preferred height must be positive")
                assertTrue(component.minimumSize.width > 0, "minimum width must be positive")
                assertEquals(component.preferredSize, component.minimumSize)
            } finally {
                widget.dispose()
            }
        }
    }

    @Test
    fun `peak and off-peak icons paint expected dot colours`() {
        val offPeak = StatusDotIcon.forPeriod(RatePeriod.OFF_PEAK)
        val peak = StatusDotIcon.forPeriod(RatePeriod.PEAK)
        assertSame(offPeak, StatusDotIcon.forPeriod(RatePeriod.OFF_PEAK))
        assertSame(peak, StatusDotIcon.forPeriod(RatePeriod.PEAK))

        val offPeakPixel = paintCenterPixel(offPeak)
        val peakPixel = paintCenterPixel(peak)
        assertEquals(0xFF3FB950.toInt(), offPeakPixel)
        assertEquals(0xFFF85149.toInt(), peakPixel)
    }

    @Test
    fun `popup panel and widget construct without accessible context NPE`() {
        onEdt {
            val now = Instant.parse("2026-01-05T02:00:00Z")
            val calculator = DeepSeekPricingCalculator(ChineseHolidayProvider(FakeHolidayCache()))
            val snapshot = snapshotAt(now, calculator)
            val panel = DeepSeekPopupPanel(
                snapshotProvider = { snapshot },
                pricingAt = calculator::calculate,
                onRefreshRequested = {}
            )
            val widget = DeepSeekStatusBarWidget(
                project = null,
                serviceProvider = { error("service must not be accessed during construction") },
                clock = { now }
            )
            try {
                panel.applySnapshot(snapshot)
                assertEquals("DeepSeek Status", panel.getAccessibleContext()?.accessibleName)
                val label = assertInstanceOf(JBLabel::class.java, widget.getComponent())
                assertEquals("DeepSeek Status", label.getAccessibleContext()?.accessibleName)
                assertTrue(panel.preferredSize.width > 0 || panel.componentCount > 0)
            } finally {
                panel.dispose()
                widget.dispose()
            }
        }
    }

    @Test
    fun `applying snapshot updates text tooltip and period icon`() {
        onEdt {
            val now = Instant.parse("2026-01-05T02:00:00Z")
            val calculator = DeepSeekPricingCalculator(ChineseHolidayProvider(FakeHolidayCache()))
            val snapshot = snapshotAt(now, calculator)
            val widget = DeepSeekStatusBarWidget(
                project = null,
                serviceProvider = { error("service must not be accessed") },
                clock = { now }
            )
            try {
                widget.applySnapshot(snapshot)
                val label = assertInstanceOf(JBLabel::class.java, widget.getComponent())
                assertTrue(label.text.isNotBlank())
                assertTrue(label.text.contains("2:00:00"), label.text)
                val tooltip = label.toolTipText
                assertNotNull(tooltip)
                assertFalse(tooltip!!.contains("<html>"), tooltip)
                assertFalse(tooltip.contains("\n"), tooltip)
                assertTrue(tooltip.startsWith("DeepSeek Peak · "), tooltip)
                assertSame(StatusDotIcon.forPeriod(RatePeriod.PEAK), label.icon)
            } finally {
                widget.dispose()
            }
        }
    }

    @Test
    fun `widget tooltip formats as clean one-line summary`() {
        val now = Instant.parse("2026-01-05T00:30:00Z")
        val calculator = DeepSeekPricingCalculator(ChineseHolidayProvider(FakeHolidayCache()))
        val snapshot = snapshotAt(now, calculator)
        val tooltip = StatusFormatting.widgetTooltipText(
            snapshot = snapshot,
            zone = ZoneId.of("America/Denver"),
            now = now
        )
        assertEquals("DeepSeek Off-Peak (-50%) · Peak at 6:00 PM MST", tooltip)
    }

    private fun snapshotAt(
        now: Instant,
        calculator: DeepSeekPricingCalculator
    ): StatusSnapshot = StatusSnapshot(
        instant = now,
        pricing = calculator.calculate(now),
        balance = BalanceState.NotConfigured,
        settings = DeepSeekSettings(showBalance = false),
        holidayStatus = HolidayYearStatus(
            year = 2026,
            source = HolidaySource.LUNAR_FALLBACK,
            fetchedAt = null,
            lastAttempt = null,
            holidayCount = null
        ),
        apiKeyConfigured = false,
        lastBalanceAttempt = null,
        balanceFetchInProgress = false
    )

    private fun paintCenterPixel(icon: StatusDotIcon): Int {
        val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            icon.paintIcon(null, g, 0, 0)
        } finally {
            g.dispose()
        }
        return image.getRGB(icon.iconWidth / 2, icon.iconHeight / 2)
    }

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            block()
        } else {
            var failure: Throwable? = null
            SwingUtilities.invokeAndWait {
                try {
                    block()
                } catch (t: Throwable) {
                    failure = t
                }
            }
            failure?.let { throw it }
        }
    }
}
