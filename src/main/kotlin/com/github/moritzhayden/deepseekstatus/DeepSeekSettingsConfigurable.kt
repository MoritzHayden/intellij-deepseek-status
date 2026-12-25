package com.github.moritzhayden.deepseekstatus

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class DeepSeekSettingsConfigurable : Configurable {
    private var panelComponent: JComponent? = null
    private var apiKeyField: JBPasswordField? = null
    private var intervalSpinner: JBIntSpinner? = null
    private var showBalanceCheck: JBCheckBox? = null
    private var showNextCheck: JBCheckBox? = null
    private var showSecondsCheck: JBCheckBox? = null
    private var themeCombo: ComboBox<PopupThemeMode>? = null
    private var testButton: JButton? = null
    private var testStatusLabel: JLabel? = null

    private var loadedApiKey: String? = null
    private var keyLoaded = false
    private var userEditedKey = false
    private var updatingUi = false
    private var loadGeneration = 0

    private val apiKeyStore = ApiKeyStore()
    private val settingsService: DeepSeekSettingsService by lazy { service() }
    private val statusService: DeepSeekStatusService by lazy { service() }

    override fun getDisplayName(): String = "DeepSeek Status"

    override fun createComponent(): JComponent {
        val newPanel = panel {
            row("API Key:") {
                val cell = passwordField()
                    .resizableColumn()
                    .align(AlignX.FILL)
                    .comment("Stored securely in the IDE password safe. Never logged or displayed in the status bar.")
                val field = cell.component
                apiKeyField = field
                field.document.addDocumentListener(object : DocumentListener {
                    override fun insertUpdate(e: DocumentEvent) {
                        if (!updatingUi) userEditedKey = true
                    }

                    override fun removeUpdate(e: DocumentEvent) {
                        if (!updatingUi) userEditedKey = true
                    }

                    override fun changedUpdate(e: DocumentEvent) {
                        if (!updatingUi) userEditedKey = true
                    }
                })
            }
            row("Balance polling interval:") {
                val spinnerCell = spinner(
                    DeepSeekSettings.MIN_POLLING_INTERVAL_MINUTES..DeepSeekSettings.MAX_POLLING_INTERVAL_MINUTES,
                    DeepSeekSettings.DEFAULT_POLLING_INTERVAL_MINUTES
                )
                intervalSpinner = spinnerCell.component
                label("minutes (balance polling is skipped when no API key is configured)")
            }
            row {
                val check = checkBox("Show account balance in status bar")
                showBalanceCheck = check.component
            }
            row {
                val check = checkBox("Show next period label in status bar")
                showNextCheck = check.component
            }
            row {
                val check = checkBox("Show seconds in status bar countdown (H:MM:SS instead of Hh Mm)")
                showSecondsCheck = check.component
            }
            row("Popup theme:") {
                val renderer = object : SimpleListCellRenderer<PopupThemeMode>() {
                    override fun customize(
                        list: JList<out PopupThemeMode>,
                        value: PopupThemeMode,
                        index: Int,
                        selected: Boolean,
                        hasFocus: Boolean
                    ) {
                        text = themeModeLabel(value)
                    }
                }
                val combo = comboBox(PopupThemeMode.entries, renderer)
                combo.component.maximumRowCount = PopupThemeMode.entries.size
                themeCombo = combo.component
                label("Dark is the default; System follows the active IDE theme.")
            }
            row {
                testButton = button("Test Connection") {
                    testConnection()
                }.component
            }
            row {
                testStatusLabel = label("").component
            }
        }
        panelComponent = newPanel
        loadGeneration++
        return newPanel
    }

    override fun reset() {
        if (panelComponent == null) return
        val settings = settingsService.settings
        updatingUi = true
        try {
            intervalSpinner?.number = settings.pollingIntervalMinutes
            showBalanceCheck?.isSelected = settings.showBalance
            showNextCheck?.isSelected = settings.showNextTransition
            showSecondsCheck?.isSelected = settings.showSeconds
            themeCombo?.selectedItem = settings.popupThemeMode
            apiKeyField?.text = ""
            testStatusLabel?.text = ""
            testButton?.isEnabled = true
        } finally {
            updatingUi = false
        }
        loadedApiKey = null
        keyLoaded = false
        userEditedKey = false
        loadStoredApiKeyAsync()
    }

    private fun loadStoredApiKeyAsync() {
        val generation = ++loadGeneration
        ApplicationManager.getApplication().executeOnPooledThread {
            val key = try {
                apiKeyStore.readApiKey()
            } catch (e: Exception) {
                null
            }
            ApplicationManager.getApplication().invokeLater {
                if (panelComponent == null || generation != loadGeneration) return@invokeLater
                val field = apiKeyField ?: return@invokeLater
                if (userEditedKey) return@invokeLater
                updatingUi = true
                try {
                    field.text = key.orEmpty()
                } finally {
                    updatingUi = false
                }
                loadedApiKey = key
                keyLoaded = true
            }
        }
    }

    override fun isModified(): Boolean {
        val settings = settingsService.settings
        val interval = intervalSpinner?.number ?: settings.pollingIntervalMinutes
        val showBalance = showBalanceCheck?.isSelected ?: settings.showBalance
        val showNext = showNextCheck?.isSelected ?: settings.showNextTransition
        val showSeconds = showSecondsCheck?.isSelected ?: settings.showSeconds
        val themeMode = themeCombo?.selectedItem as? PopupThemeMode ?: settings.popupThemeMode
        if (interval != settings.pollingIntervalMinutes ||
            showBalance != settings.showBalance ||
            showNext != settings.showNextTransition ||
            showSeconds != settings.showSeconds ||
            themeMode != settings.popupThemeMode
        ) {
            return true
        }

        if (keyLoaded || userEditedKey) {
            val currentKey = passwordText(apiKeyField).trim()
            val baselineKey = loadedApiKey?.trim().orEmpty()
            return currentKey != baselineKey
        }
        return false
    }

    override fun apply() {
        val current = settingsService.settings
        val newSettings = DeepSeekSettings(
            pollingIntervalMinutes = intervalSpinner?.number ?: DeepSeekSettings.DEFAULT_POLLING_INTERVAL_MINUTES,
            showBalance = showBalanceCheck?.isSelected ?: true,
            showNextTransition = showNextCheck?.isSelected ?: false,
            showSeconds = showSecondsCheck?.isSelected ?: true,
            popupThemeMode = themeCombo?.selectedItem as? PopupThemeMode ?: current.popupThemeMode
        )
        settingsService.update(newSettings)
        statusService.onSettingsChanged()

        if (keyLoaded || userEditedKey) {
            val newKey = passwordText(apiKeyField).trim().takeIf { it.isNotEmpty() }
            val oldKey = loadedApiKey?.trim()?.takeIf { it.isNotEmpty() }
            if (newKey != oldKey) {
                statusService.updateApiKey(newKey)
            }
            loadedApiKey = newKey
            keyLoaded = true
            userEditedKey = false
            loadGeneration++
        }
    }

    private fun testConnection() {
        val key = passwordText(apiKeyField).trim()
        val button = testButton ?: return
        val statusLabel = testStatusLabel ?: return
        if (key.isEmpty()) {
            statusLabel.text = "Enter an API key first."
            return
        }
        button.isEnabled = false
        statusLabel.text = "Testing connection…"
        statusService.testConnection(key) { result ->
            if (panelComponent == null) return@testConnection
            button.isEnabled = true
            statusLabel.text = when (result) {
                is BalanceFetchResult.Success -> {
                    val summary = result.infos.joinToString("; ") { info ->
                        "${StatusFormatting.formatMoney(info.totalBalance, info.currency)} ${info.currency}"
                    }
                    val availability = if (result.isAvailable) "" else " (account unavailable)"
                    "Connection OK$availability: ${summary.ifBlank { "no balances reported" }}"
                }
                is BalanceFetchResult.Unauthorized -> "Invalid API key (401 Unauthorized)."
                is BalanceFetchResult.HttpError -> "Balance API returned HTTP ${result.statusCode}."
                is BalanceFetchResult.NetworkError -> "Network error: ${result.message}"
                is BalanceFetchResult.Malformed -> "Malformed balance response: ${result.message}"
            }
        }
    }

    private fun passwordText(field: JBPasswordField?): String {
        val chars = field?.password ?: return ""
        return try {
            String(chars)
        } finally {
            chars.fill('\u0000')
        }
    }

    override fun disposeUIResources() {
        loadGeneration++
        panelComponent = null
        apiKeyField = null
        intervalSpinner = null
        showBalanceCheck = null
        showNextCheck = null
        showSecondsCheck = null
        themeCombo = null
        testButton = null
        testStatusLabel = null
    }

    private fun themeModeLabel(mode: PopupThemeMode): String = when (mode) {
        PopupThemeMode.DARK -> "Dark"
        PopupThemeMode.LIGHT -> "Light"
        PopupThemeMode.SYSTEM -> "System"
    }
}
