<h1 align="center">IntelliJ DeepSeek Status</h1>

<p align="center">
  <a href="https://github.com/MoritzHayden/intellij-deepseek-status/actions/workflows/build.yml">
    <img src="https://github.com/MoritzHayden/intellij-deepseek-status/actions/workflows/build.yml/badge.svg" alt="Build">
  </a>
  <a href="https://github.com/MoritzHayden/intellij-deepseek-status/releases">
    <img src="https://img.shields.io/github/v/release/MoritzHayden/intellij-deepseek-status" alt="Release">
  </a>
  <a href="https://plugins.jetbrains.com/plugin/37723-deepseek-status">
    <img src="https://img.shields.io/badge/JetBrains%20Marketplace-DeepSeek%20Status-000000?logo=jetbrains&logoColor=white" alt="JetBrains Marketplace">
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-4caf50?logo=opensourceinitiative&logoColor=white" alt="License: MIT">
  </a>
</p>

<p align="center">
  <a href="https://plugins.jetbrains.com/plugin/37723-deepseek-status">
    <img src="https://img.shields.io/jetbrains/plugin/d/37723-deepseek-status.svg" alt="JetBrains Marketplace Downloads">
  </a>
  <a href="https://plugins.jetbrains.com/plugin/37723-deepseek-status">
    <img src="https://img.shields.io/jetbrains/plugin/r/rating/37723-deepseek-status.svg" alt="JetBrains Marketplace Rating">
  </a>
  <a href="https://kotlinlang.org">
    <img src="https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin">
  </a>
  <a href="https://www.jetbrains.com/idea/">
    <img src="https://img.shields.io/badge/IntelliJ%20IDEA-2026.3%2B-000000?logo=intellijidea&logoColor=white" alt="IntelliJ IDEA">
  </a>
</p>

A lightweight JetBrains IDE status bar widget for **IntelliJ IDEA 2026.3+** and compatible JetBrains IDEs. It shows DeepSeek API Peak/Off-Peak pricing windows, active token rates, and your live account balance without leaving the IDE.

## Features

- **Peak vs. Off-Peak indicator** calculated locally in UTC:
  - **Peak:** Monday–Friday, `01:00–04:00 UTC` and `06:00–10:00 UTC`.
  - **Off-Peak:** all other weekday hours, plus weekends and Chinese public holidays at **50% off**.
- **Active token rates** for `deepseek-flash` (`DeepSeek-V4.1-Flash-1214`) and `deepseek-v4-pro` (`DeepSeek-V4-Pro-0813`), including cache hit, cache miss, and output rates per 1M tokens.
- **Live account balance** from `GET https://api.deepseek.com/user/balance` using an optional API key stored in the IDE password safe.
- **Official Chinese holidays** from [holiday-cn](https://github.com/NateScarlet/holiday-cn), cached locally for 24 hours with automatic next-year prefetch in November/December and a deterministic offline lunar-calendar fallback.
- **Custom status bar widget** with a live countdown timer, colored status dot (green `#3FB950` Off-Peak / red `#F85149` Peak), balance readout, hover highlight, and rich tooltip.
- **Dashboard popup** with a hero status card, 24-hour price timeline with a Local/UTC segmented toggle, side-by-side active vs. next rate comparison, holiday/sync metadata footer, quick refresh icon, and direct Settings shortcut.
- **Background-only I/O** via coroutines and `java.net.http.HttpClient`; polling happens once per IDE process, shared across all open projects.

### Status bar examples

```text
● 5:19:17 · $12.40   # green dot during Off-Peak (-50%)
● 5:19:17 · $12.40   # red dot during Peak (standard rate)
● 5h 19m · $12.40    # seconds disabled in Settings
```

The dot sits immediately left of the countdown (`H:MM:SS` by default, `Hh Mm` when seconds are disabled), followed by the primary balance when an API key is configured. Hovering shows a highlighted hover state and a tooltip with the active period, discount (`-50%` vs `Standard`), current rates, next transition time, and balance details. Clicking opens the dashboard popup.

<p align="center">
  <img src="docs/images/status-bar.png" alt="Status bar widget showing a green off-peak dot, countdown, and account balance" width="244">
  <br>
  <sub>Off-Peak status bar widget with a live countdown and account balance</sub>
</p>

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
3. Holiday dates are evaluated on the Chinese local calendar date (UTC+8). The popup footer shows whether the **Official State Council Cache** or **Lunar Fallback** is currently in use.

## Dashboard popup

Clicking the status bar widget opens a 440px dashboard popup with four sections:

1. **Hero status card** — tinted emerald/red card with a glowing status dot, pill label (`OFF-PEAK · HALF PRICE` or `PEAK · STANDARD RATE`), balance pill + refresh icon button, a large tabular `H:MM:SS` countdown ticking every second, and the next transition line in your selected timezone.
2. **Price windows & 24-hour timeline** — four cycling window rows with the active row highlighted, plus a proportional green/red timeline bar with a live current-time needle and a compact `[ Local | UTC ]` toggle that converts every timestamp and shows the active zone label (for example `America/Denver · GMT-7` or `UTC · GMT+0`).
3. **Active vs. next rate comparison** — side-by-side **DeepSeek V4.1 Flash** and **DeepSeek V4 Pro** columns with `INPUT`, `CACHED`, and `OUTPUT` prices for the active period, followed by the upcoming transition state and muted upcoming rates in the same column alignment.
4. **Footer metadata strip** — holiday calendar source, last balance sync time, and a gear button that opens **Settings → Tools → DeepSeek Status**.

## Screenshots

### Dashboard popup

The dashboard adapts to the selected theme and can display price windows in either your local timezone or UTC.

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/dashboard-local-dark.png" alt="Dashboard popup in dark theme showing price windows in local time" width="340"><br>
      <sub><b>Local time · Dark theme</b></sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/dashboard-local-light.png" alt="Dashboard popup in light theme showing price windows in local time" width="340"><br>
      <sub><b>Local time · Light theme</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/dashboard-utc-dark.png" alt="Dashboard popup in dark theme showing price windows in UTC" width="340"><br>
      <sub><b>UTC · Dark theme</b></sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/dashboard-utc-light.png" alt="Dashboard popup in light theme showing price windows in UTC" width="340"><br>
      <sub><b>UTC · Light theme</b></sub>
    </td>
  </tr>
</table>

## Installation

### From JetBrains Marketplace

Install [DeepSeek Status](https://plugins.jetbrains.com/plugin/37723-deepseek-status) from the JetBrains Marketplace or search for **DeepSeek Status** in **Settings / Preferences → Plugins → Marketplace**.

### From a release archive

1. Download the latest `intellij-deepseek-status-*.zip` from [Releases](https://github.com/MoritzHayden/intellij-deepseek-status/releases).
2. Open **Settings / Preferences → Plugins**.
3. Click the gear icon → **Install Plugin from Disk…** and select the downloaded zip.
4. Restart the IDE if prompted.

### Build from source

Requires **JDK 21** (the project is configured for the IntelliJ Platform 2026.3 / build `263`).

```bash
./gradlew buildPlugin
# Archive: build/distributions/intellij-deepseek-status-0.3.1.zip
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
| **Show account balance in status bar** | Toggles the balance segment next to the countdown. |
| **Show next period label in status bar** | Appends a compact next-period indicator (for example `→ Peak`) after the countdown/balance. |
| **Show seconds in status bar countdown** | Switches the collapsed widget between `H:MM:SS` (default) and `Hh Mm`. The popup countdown always ticks in `H:MM:SS`. |
| **Test Connection** | Calls the balance endpoint with the entered key on a background thread and reports the result without saving it. |

You can also obtain an API key from [platform.deepseek.com](https://platform.deepseek.com/).

<p align="center">
  <img src="docs/images/settings.png" alt="DeepSeek Status settings page under Tools, showing API key, polling interval, display toggles, popup theme, and connection test" width="800">
  <br>
  <sub><b>Settings → Tools → DeepSeek Status</b></sub>
</p>

## Security & privacy

- The API key is stored only in the IDE `PasswordSafe` and sent only to `https://api.deepseek.com/user/balance` in an `Authorization: Bearer` header.
- The key is never logged, included in exception messages, or displayed in the widget, tooltip, popup, or test fixtures.
- Network calls and PasswordSafe access always run on background threads/IO dispatchers, never on the EDT.
- Balance failures degrade gracefully: `401` surfaces an invalid-key state; network/timeout/malformed responses retain the last known balance with a stale timestamp and retry on the next scheduled poll.
- The plugin is disposable and cleans up coroutine scopes, listeners, status bar registrations, and all 1-second UI countdown timers (widget and popup) when unloaded or closed.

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
  StatusFormatting.kt               Countdown/timer, rates, money, timezone, tooltip formatting
  StatusVisuals.kt                  Theme-adaptive colors, fonts, card/dot/pill painting helpers
  DeepSeekStatusBarWidget.kt        Custom component status bar widget (dot + countdown + balance) + factory
  DeepSeekStatusPopup.kt            Dashboard popup (hero, timeline, rate comparison, footer)
  DeepSeekSettingsConfigurable.kt   Tools settings page (Kotlin UI DSL v2)
src/main/resources/META-INF/
  plugin.xml                        Plugin manifest and extension registrations
  pluginIcon.svg                    40×40 plugin icon
src/test/kotlin/...                 JUnit 5 test suite
```

## CI/CD & releasing

- `.github/workflows/build.yml` runs tests and builds/uploads the plugin zip on pushes and pull requests to `main`.
- `.github/workflows/release.yml` runs on `v*` tags, creates a GitHub Release with the plugin zip attached, and publishes updates to the existing [JetBrains Marketplace listing](https://plugins.jetbrains.com/plugin/37723-deepseek-status) when the `PUBLISH_TOKEN` secret is configured.
- The current released tag is `v0.3.0`. `pluginVersion` in `gradle.properties` is set to `0.3.1` for the next release; the tag must match it and be greater than `0.3.0` (for example `0.3.1` or `0.4.0`).

To publish a release:

1. Configure repository secrets: `PUBLISH_TOKEN`, `CERTIFICATE_CHAIN`, `PRIVATE_KEY`, and `PRIVATE_KEY_PASSWORD` (or sign locally and upload manually to the Marketplace).
2. Update `pluginVersion` in `gradle.properties` to the next version, for example `0.3.1`.
3. Tag and push:
   ```bash
   git tag v0.3.1
   git push origin v0.3.1
   ```

## License

[MIT](LICENSE) © 2026 Hayden Moritz
