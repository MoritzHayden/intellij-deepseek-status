AGENTS.md — intellij-deepseek-status


1. Project Overview

intellij-deepseek-status is a lightweight JetBrains IDE status bar plugin (targeting IntelliJ IDEA 2026.3+ and compatible JetBrains IDEs) that tracks:
1. DeepSeek API Peak vs. Off-Peak Pricing Windows (local UTC calculation).
2. Active Token Rates for deepseek-flash and deepseek-v4-pro.
3. Live Account Balance via GET https://api.deepseek.com/user/balance (optional, requires user API key).

2. Tech Stack & Target Platform

• Language: Kotlin (JVM 21)
• Build System: Gradle with Kotlin DSL (build.gradle.kts) and IntelliJ Platform Gradle Plugin 2.x (org.jetbrains.intellij.platform)
• Target IDE: IntelliJ IDEA 2026.3 (sinceBuild = "263", open untilBuild or compatible range)
• HTTP & Serialization: java.net.http.HttpClient + kotlinx.serialization (avoid heavy external dependencies like OkHttp or Retrofit to keep the plugin .zip lightweight and prevent classloader conflicts)
• Credential Storage: com.intellij.ide.passwordSafe.PasswordSafe with CredentialAttributes

3. Domain Specifications & Business Logic


A. DeepSeek Pricing & Schedule (Static Local Calculation)

DeepSeek does not expose a live pricing REST endpoint. Calculate rates locally in UTC:
• Peak Hours: Monday through Friday, 01:00–04:00 UTC and 06:00–10:00 UTC (excluding Chinese public holidays).
• Off-Peak Hours: All other weekday hours, plus all Saturdays, Sundays, and Chinese public holidays in full (0.5x multiplier / 50% discount on all token rates).
• Base Token Rates (USD per 1M tokens):
	• deepseek-flash (DeepSeek-V4.1-Flash-1214):
		• Peak: $0.30 input (cache miss) | $0.006 input (cache hit) | $1.20 output
		• Off-Peak: $0.15 input (cache miss) | $0.003 input (cache hit) | $0.60 output
	• deepseek-v4-pro (DeepSeek-V4-Pro-0813):
		• Peak: $1.32 input (cache miss) | $0.044 input (cache hit) | $3.96 output
		• Off-Peak: $0.66 input (cache miss) | $0.022 input (cache hit) | $1.98 output

B. DeepSeek Balance API

• Endpoint: GET https://api.deepseek.com/user/balance
• Headers: Authorization: Bearer <DEEPSEEK_API_KEY>, Accept: application/json
• Expected JSON Response:json
{
  "is_available": true,
  "balance_infos": [
    {
      "currency": "USD",
      "total_balance": "10.00",
      "granted_balance": "0.00",
      "topped_up_balance": "10.00"
    }
  ]
}
Use code with caution.
• Error Handling:
	• 401 Unauthorized: Surface an invalid API key state in the widget tooltip/popup without throwing unhandled IDE exceptions.
	• Network/timeout errors: Fail gracefully, retain last known balance with a stale timestamp, and retry on the next scheduled poll.

4. IntelliJ Platform Architecture Rules

• Extension Points (plugin.xml):
	• Register statusBarWidgetFactory (com.intellij.openapi.wm.StatusBarWidgetFactory).
	• Register applicationConfigurable (com.intellij.openapi.options.Configurable) under parentId="tools" for plugin settings (API key input, polling interval, display format toggles).
	• Register an application-level service (@Service(Service.Level.APP)) to share rate/balance state across multiple open IDE project windows so polling happens once globally, not once per open window.
• Threading & Concurrency:
	• NEVER perform network I/O or PasswordSafe blocking reads on the Event Dispatch Thread (EDT).
	• Use Kotlin Coroutines injected via the service scope (CoroutineScope) with Dispatchers.IO for HTTP calls.
	• Trigger status bar UI refreshes via StatusBar.updateWidget(WIDGET_ID) safely on the EDT or through ApplicationManager.getApplication().invokeLater.
• Lifecycle & Disposal:
	• Implement Disposable properly on widgets and background schedulers to prevent memory leaks when projects close or the plugin is dynamically unloaded.

5. plugin.xml Naming Guardrails

• Plugin <name>: Must be DeepSeek Status (JetBrains Marketplace strictly prohibits words like IntelliJ, JetBrains, or Plugin inside <name>).
• Plugin <id>: Use reverse-DNS format (e.g., com.github.yourusername.deepseekstatus).

6. Build, Test, and Verification Commands

Before marking any task complete, run and verify:
• ./gradlew test — Unit tests (must cover UTC peak/off-peak boundary transitions, weekend rollovers, holiday overrides, and JSON parsing).
• ./gradlew buildPlugin — Verifies plugin.xml schema, packaging, and archive generation in build/distributions/.
• ./gradlew verifyPlugin — Runs the IntelliJ Plugin Verifier against the target IDE build.

7. Code Style & Security Constraints

• Secrets: Never log the user's DeepSeek API key in idea.log, exception messages, or test fixtures.
• Immutability: Model pricing schedules, API responses, and widget state as immutable Kotlin data class instances.
• Scope Discipline: Keep UI minimal—use native IntelliJ JBUI, SimpleColoredComponent, and standard Swing/Kotlin UI DSL v2 (panel { ... }) for the Settings page.

8. Implementation Notes (Current)

• Plugin ID: com.github.moritzhayden.deepseekstatus. Marketplace numeric Plugin ID: 37723. Marketplace URL: https://plugins.jetbrains.com/plugin/37723-deepseek-status. Vendor: Hayden Moritz (https://github.com/MoritzHayden).
• Versioning: the current released Git tag is `v0.3.0`; the project version in `gradle.properties` is `0.3.1` (Gradle injects it into `plugin.xml`), prepared for the next release. Release versions must be greater than the previous tag; future releases after `0.3.1` must exceed `0.3.1` to publish an update to Marketplace listing 37723.
• Toolchain: Gradle 9.9.1 wrapper, Kotlin 2.4.21 / JVM 21, IntelliJ Platform Gradle Plugin 2.20.1, platformVersion 2026.3, sinceBuild 263, kotlinx-serialization-json 1.13.0.
• Holiday fallback is pure Kotlin (no ICU dependency): 1900–2099 lunar conversion table, Qingming via apparent solar longitude 15° in UTC+8, plus Jan 1, Lunar New Year's Eve + days 1–3, May 1, lunar 5/5, lunar 8/15, Oct 1–3.
• Official holiday cache is a PersistentStateComponent (`deepseek-status-holidays.xml`), refreshed at most once per 24h; next year prefetched in Nov/Dec. Settings persist in `deepseek-status.xml`.
• Application services: DeepSeekStatusService (coroutine ticker/polling, immutable StatusSnapshot broadcast via invokeLater), DeepSeekSettingsService, HolidayCacheService.
• UI: CustomStatusBarWidget (JPanel with Graphics2D dot, 1s countdown timer, hover highlight, rich tooltip) + 440px custom-painted dashboard JBPopup (hero card, Local/UTC price-window timeline, rate comparison, footer metadata); Settings Configurable uses Kotlin UI DSL v2 `panel { ... }`, PasswordField, spinner, toggles (including showSeconds), Test Connection.
• CI: `.github/workflows/build.yml` (test + buildPlugin + artifact upload) and `.github/workflows/release.yml` (tag-triggered release via softprops/action-gh-release@v2 + guarded publishPlugin using PUBLISH_TOKEN/signing secrets).
• Local JDK 21 note: if the default `java` is not 21, set `JAVA_HOME` to a JDK 21 installation before running Gradle.

Commands:
• ./gradlew test
• ./gradlew buildPlugin
• ./gradlew verifyPlugin
• ./gradlew runIde
