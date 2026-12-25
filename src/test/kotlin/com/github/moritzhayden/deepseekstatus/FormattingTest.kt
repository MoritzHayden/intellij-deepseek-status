package com.github.moritzhayden.deepseekstatus

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class FormattingTest {
    @Test
    fun `timer formats tabular H MM SS and compact hours minutes`() {
        val now = Instant.parse("2026-01-05T03:40:43Z")
        val target = now.plus(Duration.ofHours(5).plusMinutes(19).plusSeconds(17))
        assertEquals("5:19:17", StatusFormatting.formatTimer(target, now, showSeconds = true))
        assertEquals("5h 19m", StatusFormatting.formatTimer(target, now, showSeconds = false))

        val zero = StatusFormatting.formatTimer(now, now, showSeconds = true)
        assertEquals("0:00:00", zero)
    }

    @Test
    fun `timer supports countdowns longer than a day`() {
        val now = Instant.parse("2026-01-10T02:00:00Z")
        val target = now.plus(Duration.ofHours(47).plusMinutes(1).plusSeconds(2))
        assertEquals("47:01:02", StatusFormatting.formatTimer(target, now, showSeconds = true))
        assertEquals("47h 1m", StatusFormatting.formatTimer(target, now, showSeconds = false))
    }

    @Test
    fun `zone labels include id and GMT offset`() {
        val winter = Instant.parse("2026-01-15T12:00:00Z")
        val utcLabel = StatusFormatting.zoneLabel(ZoneOffset.UTC, winter)
        assertEquals("UTC · GMT+0", utcLabel)

        val denver = ZoneId.of("America/Denver")
        val label = StatusFormatting.zoneLabel(denver, winter)
        assertTrue(label.startsWith("America/Denver · GMT-"), label)
    }

    @Test
    fun `settings service round-trips showSeconds`() {
        val service = DeepSeekSettingsService()
        assertTrue(service.settings.showSeconds)
        service.update(DeepSeekSettings(showSeconds = false))
        assertEquals(false, service.settings.showSeconds)
    }

    @Test
    fun `settings service defaults popup theme to dark and persists theme mode`() {
        val service = DeepSeekSettingsService()
        assertEquals(PopupThemeMode.DARK, service.settings.popupThemeMode)
        assertEquals(PopupThemeMode.DARK, service.state.popupThemeMode)

        service.update(service.settings.copy(popupThemeMode = PopupThemeMode.LIGHT))
        assertEquals(PopupThemeMode.LIGHT, service.settings.popupThemeMode)
        assertEquals(PopupThemeMode.LIGHT, service.state.popupThemeMode)

        val restored = DeepSeekSettingsService()
        restored.loadState(service.state)
        assertEquals(PopupThemeMode.LIGHT, restored.settings.popupThemeMode)

        restored.update(restored.settings.copy(popupThemeMode = PopupThemeMode.SYSTEM))
        assertEquals(PopupThemeMode.SYSTEM, restored.settings.popupThemeMode)
        assertEquals(PopupThemeMode.SYSTEM, restored.state.popupThemeMode)
    }
}
