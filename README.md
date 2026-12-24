# DeepSeek Status

[![Build](https://github.com/MoritzHayden/intellij-deepseek-status/actions/workflows/build.yml/badge.svg)](https://github.com/MoritzHayden/intellij-deepseek-status/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/MoritzHayden/intellij-deepseek-status)](https://github.com/MoritzHayden/intellij-deepseek-status/releases)
[![JetBrains Marketplace](https://img.shields.io/jetbrains/plugin/v/com.github.moritzhayden.deepseekstatus?label=marketplace)](https://plugins.jetbrains.com/plugin/com.github.moritzhayden.deepseekstatus)
[![Downloads](https://img.shields.io/jetbrains/plugin/d/com.github.moritzhayden.deepseekstatus)](https://plugins.jetbrains.com/plugin/com.github.moritzhayden.deepseekstatus)
[![Rating](https://img.shields.io/jetbrains/plugin/r/rating/com.github.moritzhayden.deepseekstatus)](https://plugins.jetbrains.com/plugin/com.github.moritzhayden.deepseekstatus)
[![License: MIT](https://img.shields.io/github/license/MoritzHayden/intellij-deepseek-status)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![IntelliJ IDEA](https://img.shields.io/badge/IntelliJ%20IDEA-2026.3%2B-000000?logo=intellijidea&logoColor=white)](https://www.jetbrains.com/idea/)

A lightweight JetBrains IDE status bar widget for **IntelliJ IDEA 2026.3+** and compatible JetBrains IDEs. It shows DeepSeek API Peak/Off-Peak pricing windows, active token rates, and your live account balance without leaving the IDE.

## Features

- **Peak vs. Off-Peak indicator** calculated locally in UTC:
  - **Peak:** Monday–Friday, `01:00–04:00 UTC` and `06:00–10:00 UTC`.
  - **Off-Peak:** all other weekday hours, plus weekends and Chinese public holidays at **50% off**.
- **Active token rates** for `deepseek-flash` (`DeepSeek-V4.1-Flash-1214`) and `deepseek-v4-pro` (`DeepSeek-V4-Pro-0813`), including cache hit, cache miss, and output rates per 1M tokens.
- **Live account balance** from `GET https://api.deepseek.com/user/balance` using an optional API key stored in the IDE password safe.
- **Official Chinese holidays** from [holiday-cn](https://github.com/NateScarlet/holiday-cn), cached locally for 24 hours with automatic next-year prefetch in November/December and a deterministic offline lunar-calendar fallback.
- **Status bar popup** with current window, reason, holiday source, countdown to the next transition, full rate table, balance breakdown, and **Refresh Now**.
- **Background-only I/O** via coroutines and `java.net.http.HttpClient`; polling happens once per IDE process, shared across all open projects.

### Status bar examples

```text
DS: Off-Peak (-50%) | $12.40
DS: Peak | $12.40
DS: Off-Peak (-50%) | $12.40 | Peak in 2h 14m
```

The status bar text is compact; hover for tooltip details or click to open the popup.

## Pricing

Rates are USD per 1M tokens. Off-Peak rates are 50% of Peak rates.

| Model | Period | Input (cache miss) | Input (cache hit) | Output |
| --- | --- | ---: | ---: | ---: |
| `deepseek-flash` (DeepSeek-V4.1-Flash-1214) | Peak | $0.30 | $0.006 | $1.20 |
| `deepseek-flash` (DeepSeek-V4.1-Flash-1214) | Off-Peak | $0.15 | $0.003 | $0.60 |
| `deepseek-v4-pro` (DeepSeek-V4-Pro-0813) | Peak | $1.32 | $0.044 | $3.96 |
| `deepseek-v4-pro` (DeepSeek-V4-Pro-0813) | Off-Peak | $0.66 | $0.022 | $1.98 |

Pricing windows are calculated locally; DeepSeek does not expose a live pricing endpoint.

## Holiday data & fallback

1. **Official tier:** downloads `https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/{year}.json`, stores off-days in an application-level `PersistentStateComponent`, and refreshes at most once every 24 hours. Make-up workdays (`isOffDay: false`) are ignored as holidays. In November and December, next year's schedule is prefetched.
2. **Fallback tier:** if official data is unavailable, deterministic rules apply: Gregorian New Year (Jan 1), Lunar New Year's Eve and days 1–3, Qingming (solar longitude 15°, computed deterministically for China Standard Time), Labour Day (May 1), Dragon Boat Festival (lunar 5/5), Mid-Autumn Festival (lunar 8/15), and National Day (Oct 1–3).
3. Holiday dates are evaluated on the Chinese local calendar date (UTC+8). The popup shows whether official or fallback data is currently in use.

## Installation

### From JetBrains Marketplace

Search for **DeepSeek Status** in **Settings / Preferences → Plugins → Marketplace** and install it.

### From a release archive

1. Download the latest `intellij-deepseek-status-*.zip` from [Releases](https://github.com/MoritzHayden/intellij-deepseek-status/releases).
2. Open **Settings / Preferences → Plugins**.
3. Click the gear icon → **Install Plugin from Disk…** and select the downloaded zip.
4. Restart the IDE if prompted.

### Build from source

Requires **JDK 21** (the project is configured for the IntelliJ Platform 2026.3 / build `263`).

```bash
./gradlew buildPlugin
# Archive: build/distributions/intellij-deepseek-status-0.1.0.zip
```

Run a sandbox IDE with the plugin installed:

```bash
./gradlew runIde
```

## Configuration

Open **Settings / Preferences → Tools → DeepSeek Status**.

| Option | Description |
| --- | --- |
| **API Key** | Optional DeepSeek API key for live balance polling. Stored in `PasswordSafe` via `CredentialAttributes`; never logged or written to disk by the plugin. |
| **Balance polling interval** | Minutes between balance requests (default `15`, range `1–1440`). Polling is skipped when no key is configured. |
| **Show account balance in status bar** | Toggles the balance segment of the widget text. |
| **Show countdown to next pricing window in status bar** | Toggles the compact countdown segment of the widget text. |
| **Test Connection** | Calls the balance endpoint with the entered key on a background thread and reports the result without saving it. |

You can also obtain an API key from [platform.deepseek.com](https://platform.deepseek.com/).

## Security & privacy

- The API key is stored only in the IDE `PasswordSafe` and sent only to `https://api.deepseek.com/user/balance` in an `Authorization: Bearer` header.
- The key is never logged, included in exception messages, or displayed in the widget, tooltip, popup, or test fixtures.
- Network calls and PasswordSafe access always run on background threads/IO dispatchers, never on the EDT.
- Balance failures degrade gracefully: `401` surfaces an invalid-key state; network/timeout/malformed responses retain the last known balance with a stale timestamp and retry on the next scheduled poll.
- The plugin is disposable and cleans up coroutine scopes, listeners, and status bar registrations when unloaded.

## Development

### Requirements

- JDK 21
- Gradle wrapper included (`./gradlew`)

### Commands

```bash
./gradlew test          # Unit tests: UTC boundaries, weekends, holidays, JSON parsing, balance client
./gradlew buildPlugin   # Validates plugin.xml and packages build/distributions/*.zip
./gradlew verifyPlugin  # Runs JetBrains Plugin Verifier against the target IDE
./gradlew runIde        # Launches a sandbox IntelliJ IDEA with the plugin
```

### Project layout

```text
src/main/kotlin/com/github/moritzhayden/deepseekstatus/
  Models.kt                         Immutable domain models and pricing catalog
  DeepSeekPricingCalculator.kt      Pure UTC peak/off-peak + holiday calculation
  ChineseHolidayProvider.kt         Official holiday-cn cache + JSON parser + fallback provider
  LunarCalendar.kt                  Pure-Kotlin lunar conversion table (1900–2099)
  QingmingCalculator.kt             Deterministic solar-term calculation
  HolidayCacheService.kt            Application PersistentStateComponent for holiday cache
  DeepSeekBalanceClient.kt          HttpClient + kotlinx.serialization balance client
  DeepSeekSettings.kt               Persistent settings service + PasswordSafe key store
  DeepSeekStatusService.kt          Application-level coroutine polling/state service
  StatusFormatting.kt               Status bar text, tooltip HTML, countdown/rate formatting
  DeepSeekStatusBarWidget.kt        Status bar widget + factory
  DeepSeekStatusPopup.kt            Popup with rates, countdown, balance breakdown, refresh
  DeepSeekSettingsConfigurable.kt   Tools settings page (Kotlin UI DSL v2)
src/main/resources/META-INF/
  plugin.xml                        Plugin manifest and extension registrations
  pluginIcon.svg                    40×40 plugin icon
src/test/kotlin/...                 JUnit 5 test suite
```

## CI/CD & releasing

- `.github/workflows/build.yml` runs tests and builds/uploads the plugin zip on pushes and pull requests to `main`.
- `.github/workflows/release.yml` runs on `v*` tags, creates a GitHub Release with the plugin zip attached, and publishes to JetBrains Marketplace when the `PUBLISH_TOKEN` secret is configured.

To publish a release:

1. Configure repository secrets: `PUBLISH_TOKEN`, `CERTIFICATE_CHAIN`, `PRIVATE_KEY`, and `PRIVATE_KEY_PASSWORD` (or sign locally and upload manually to the Marketplace).
2. Tag and push:
   ```bash
   git tag v0.1.0
   git push origin v0.1.0
   ```

## License

[MIT](LICENSE) © 2026 Hayden Moritz
