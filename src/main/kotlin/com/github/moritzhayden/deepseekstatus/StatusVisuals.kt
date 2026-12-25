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
 * Explicit dashboard colour tokens. The popup defaults to the dark palette and can
 * switch to the light palette at runtime without depending on IDE theme heuristics.
 */
data class StatusPalette(
    val background: Color,
    val offPeakAccent: Color,
    val peakAccent: Color,
    val offPeakHeroBackground: Color,
    val peakHeroBackground: Color,
    val cardSurface: Color,
    val cardBorder: Color,
    val elevatedRow: Color,
    val activeOffPeakRow: Color,
    val activePeakRow: Color,
    val pillBackground: Color,
    val toggleBackground: Color,
    val toggleSelected: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val divider: Color,
    val timelineTrack: Color,
    val timelineNeedle: Color,
    val hoverOverlay: Color
) {
    fun accent(period: RatePeriod): Color =
        if (period == RatePeriod.PEAK) peakAccent else offPeakAccent

    fun heroBackground(period: RatePeriod): Color =
        if (period == RatePeriod.PEAK) peakHeroBackground else offPeakHeroBackground

    fun activeRowBackground(period: RatePeriod): Color =
        if (period == RatePeriod.PEAK) activePeakRow else activeOffPeakRow

    companion object {
        val DARK: StatusPalette = StatusPalette(
            background = Color(0x0F172A),
            offPeakAccent = Color(0x3FB950),
            peakAccent = Color(0xF85149),
            offPeakHeroBackground = Color(0x132A24),
            peakHeroBackground = Color(0x2D161C),
            cardSurface = Color(0x161E2E),
            cardBorder = Color(0x263244),
            elevatedRow = Color(0x1E293B),
            activeOffPeakRow = Color(0x1B3A2E),
            activePeakRow = Color(0x3B1D23),
            pillBackground = Color(0x1E293B),
            toggleBackground = Color(0x1E293B),
            toggleSelected = Color(0x334155),
            textPrimary = Color(0xE2E8F0),
            textSecondary = Color(0x94A3B8),
            textMuted = Color(0x64748B),
            divider = Color(0x263244),
            timelineTrack = Color(0x263244),
            timelineNeedle = Color(0xF8FAFC),
            hoverOverlay = Color(0xFFFFFF)
        )

        val LIGHT: StatusPalette = StatusPalette(
            background = Color(0xF8FAFC),
            offPeakAccent = Color(0x1A7F37),
            peakAccent = Color(0xCF222E),
            offPeakHeroBackground = Color(0xE6F6EC),
            peakHeroBackground = Color(0xFDECEC),
            cardSurface = Color(0xFFFFFF),
            cardBorder = Color(0xE2E8F0),
            elevatedRow = Color(0xF1F5F9),
            activeOffPeakRow = Color(0xD7F0E0),
            activePeakRow = Color(0xFBDDDD),
            pillBackground = Color(0xF1F5F9),
            toggleBackground = Color(0xF1F5F9),
            toggleSelected = Color(0xFFFFFF),
            textPrimary = Color(0x0F172A),
            textSecondary = Color(0x475569),
            textMuted = Color(0x64748B),
            divider = Color(0xE2E8F0),
            timelineTrack = Color(0xE2E8F0),
            timelineNeedle = Color(0x0F172A),
            hoverOverlay = Color(0x000000)
        )

        fun isSystemDark(): Boolean = !JBColor.isBright()

        fun forMode(mode: PopupThemeMode): StatusPalette = when (mode) {
            PopupThemeMode.DARK -> DARK
            PopupThemeMode.LIGHT -> LIGHT
            PopupThemeMode.SYSTEM -> if (isSystemDark()) DARK else LIGHT
        }
    }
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
