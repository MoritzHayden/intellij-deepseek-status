package com.github.moritzhayden.deepseekstatus

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D

/**
 * Theme-adaptive colour tokens for the status bar widget and dashboard popup.
 * Values use IntelliJ's JBColor(dark, light) convention so they resolve against
 * the active editor theme at paint time.
 */
object StatusPalette {
    val offPeakAccent: Color = JBColor(Color(0x3FB950), Color(0x1A7F37))
    val peakAccent: Color = JBColor(Color(0xF85149), Color(0xCF222E))

    val offPeakHeroBackground: Color = JBColor(Color(0x132A20), Color(0xE6F6EC))
    val peakHeroBackground: Color = JBColor(Color(0x2D1618), Color(0xFDECEC))

    val cardSurface: Color = JBColor(Color(0x26282D), Color(0xFFFFFF))
    val cardBorder: Color = JBColor(Color(0x393B40), Color(0xDFE1E5))
    val elevatedRow: Color = JBColor(Color(0x34373D), Color(0xF0F2F5))
    val activeOffPeakRow: Color = JBColor(Color(0x1D382C), Color(0xD7F0E0))
    val activePeakRow: Color = JBColor(Color(0x3A1F21), Color(0xFBDDDD))

    val pillBackground: Color = JBColor(Color(0x33363C), Color(0xF0F2F5))
    val toggleBackground: Color = JBColor(Color(0x1E2024), Color(0xF0F2F5))
    val toggleSelected: Color = JBColor(Color(0x3C4048), Color(0xFFFFFF))

    val textPrimary: Color = JBColor(Color(0xE6E8EB), Color(0x1F2328))
    val textSecondary: Color = JBColor(Color(0x9DA0A6), Color(0x636A72))
    val textMuted: Color = JBColor(Color(0x7A7E85), Color(0x8A9098))

    val divider: Color = JBColor(Color(0x3A3D42), Color(0xE4E6EA))
    val timelineTrack: Color = JBColor(Color(0x33363B), Color(0xE8EAED))
    val timelineNeedle: Color = JBColor(Color(0xFFFFFF), Color(0x1F2328))
    val hoverOverlay: Color = JBColor(Color(0xFFFFFF), Color(0x000000))

    fun accent(period: RatePeriod): Color =
        if (period == RatePeriod.PEAK) peakAccent else offPeakAccent

    fun heroBackground(period: RatePeriod): Color =
        if (period == RatePeriod.PEAK) peakHeroBackground else offPeakHeroBackground

    fun activeRowBackground(period: RatePeriod): Color =
        if (period == RatePeriod.PEAK) activePeakRow else activeOffPeakRow
}

object StatusFonts {
    fun sans(size: Int, style: Int = Font.PLAIN): Font =
        JBUI.Fonts.label(size.toFloat()).deriveFont(style)

    /** Monospaced font keeps countdown and rate figures tabular. */
    fun mono(size: Int, style: Int = Font.PLAIN): Font {
        val scaledSize = JBUI.Fonts.label(size.toFloat()).size.coerceAtLeast(9)
        return Font(Font.MONOSPACED, style, scaledSize)
    }
}

object StatusPaint {
    fun configure(g: Graphics2D) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
    }

    fun withAlpha(color: Color, alpha: Int): Color =
        Color(color.red, color.green, color.blue, alpha.coerceIn(0, 255))

    fun roundedShape(x: Float, y: Float, width: Float, height: Float, radius: Float): RoundRectangle2D.Float =
        RoundRectangle2D.Float(x, y, width.coerceAtLeast(0f), height.coerceAtLeast(0f), radius, radius)

    fun paintCard(g: Graphics2D, width: Int, height: Int, background: Color, border: Color, radius: Int) {
        configure(g)
        val strokeWidth = 1f
        val inset = strokeWidth / 2f
        val shape = roundedShape(
            inset,
            inset,
            width - strokeWidth,
            height - strokeWidth,
            radius.toFloat()
        )
        g.color = background
        g.fill(shape)
        g.color = border
        g.stroke = BasicStroke(strokeWidth)
        g.draw(shape)
    }

    fun drawText(g: Graphics2D, text: String, x: Int, baseline: Int, font: Font, color: Color) {
        g.font = font
        g.color = color
        g.drawString(text, x, baseline)
    }

    fun drawPill(
        g: Graphics2D,
        text: String,
        x: Int,
        top: Int,
        height: Int,
        font: Font,
        foreground: Color,
        background: Color,
        horizontalPadding: Int = JBUI.scale(8),
        border: Color? = null
    ): Int {
        g.font = font
        val fm = g.fontMetrics
        val width = fm.stringWidth(text) + horizontalPadding * 2
        val shape = roundedShape(x.toFloat(), top.toFloat(), width.toFloat(), height.toFloat(), height.toFloat())
        g.color = background
        g.fill(shape)
        if (border != null) {
            g.color = border
            g.stroke = BasicStroke(1f)
            g.draw(shape)
        }
        g.color = foreground
        val baseline = top + (height - fm.height) / 2 + fm.ascent
        g.drawString(text, x + horizontalPadding, baseline)
        return width
    }

    fun drawGlowDot(g: Graphics2D, centerX: Int, centerY: Int, radius: Int, color: Color) {
        configure(g)
        val glowOuter = radius + JBUI.scale(7)
        val glowInner = radius + JBUI.scale(4)
        g.color = withAlpha(color, 26)
        g.fillOval(centerX - glowOuter, centerY - glowOuter, glowOuter * 2, glowOuter * 2)
        g.color = withAlpha(color, 48)
        g.fillOval(centerX - glowInner, centerY - glowInner, glowInner * 2, glowInner * 2)
        g.color = color
        g.fillOval(centerX - radius, centerY - radius, radius * 2, radius * 2)
    }
}
