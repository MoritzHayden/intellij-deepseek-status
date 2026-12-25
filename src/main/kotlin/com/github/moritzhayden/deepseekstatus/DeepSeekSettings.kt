package com.github.moritzhayden.deepseekstatus

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

class DeepSeekSettingsBean {
    var pollingIntervalMinutes: Int = DeepSeekSettings.DEFAULT_POLLING_INTERVAL_MINUTES
    var showBalance: Boolean = true
    var showNextTransition: Boolean = false
    var showSeconds: Boolean = true
    var popupThemeMode: PopupThemeMode = PopupThemeMode.DARK
}

@Service(Service.Level.APP)
@State(name = "DeepSeekStatusSettings", storages = [Storage("deepseek-status.xml")])
class DeepSeekSettingsService : PersistentStateComponent<DeepSeekSettingsBean> {
    private var bean: DeepSeekSettingsBean = DeepSeekSettingsBean()

    override fun getState(): DeepSeekSettingsBean = bean

    override fun loadState(state: DeepSeekSettingsBean) {
        bean = state
        val interval = bean.pollingIntervalMinutes
        bean.pollingIntervalMinutes = if (interval <= 0) {
            DeepSeekSettings.DEFAULT_POLLING_INTERVAL_MINUTES
        } else {
            interval.coerceIn(
                DeepSeekSettings.MIN_POLLING_INTERVAL_MINUTES,
                DeepSeekSettings.MAX_POLLING_INTERVAL_MINUTES
            )
        }
    }

    val settings: DeepSeekSettings
        get() = DeepSeekSettings(
            pollingIntervalMinutes = bean.pollingIntervalMinutes.coerceIn(
                DeepSeekSettings.MIN_POLLING_INTERVAL_MINUTES,
                DeepSeekSettings.MAX_POLLING_INTERVAL_MINUTES
            ),
            showBalance = bean.showBalance,
            showNextTransition = bean.showNextTransition,
            showSeconds = bean.showSeconds,
            popupThemeMode = bean.popupThemeMode
        )

    fun update(newSettings: DeepSeekSettings) {
        bean.pollingIntervalMinutes = newSettings.pollingIntervalMinutes.coerceIn(
            DeepSeekSettings.MIN_POLLING_INTERVAL_MINUTES,
            DeepSeekSettings.MAX_POLLING_INTERVAL_MINUTES
        )
        bean.showBalance = newSettings.showBalance
        bean.showNextTransition = newSettings.showNextTransition
        bean.showSeconds = newSettings.showSeconds
        bean.popupThemeMode = newSettings.popupThemeMode
    }
}

/**
 * Stores the DeepSeek API key in the IDE PasswordSafe. Reads and writes may block on the
 * keychain and must only be performed on background threads.
 */
class ApiKeyStore {
    private val attributes = CredentialAttributes(SERVICE_NAME, USER_NAME)

    fun readApiKey(): String? =
        PasswordSafe.instance.getPassword(attributes)?.takeIf { it.isNotBlank() }

    fun saveApiKey(apiKey: String?) {
        val value = apiKey?.trim()?.takeIf { it.isNotEmpty() }
        val credentials = value?.let { Credentials(attributes.userName, it) }
        PasswordSafe.instance.set(attributes, credentials)
    }

    companion object {
        const val SERVICE_NAME = "com.github.moritzhayden.deepseekstatus"
        const val USER_NAME = "DeepSeek API Key"
    }
}
