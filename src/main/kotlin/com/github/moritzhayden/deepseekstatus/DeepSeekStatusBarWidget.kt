package com.github.moritzhayden.deepseekstatus

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.util.Consumer
import kotlinx.coroutines.CoroutineScope
import java.awt.Component
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

class DeepSeekStatusBarWidgetFactory : StatusBarWidgetFactory {
    override fun getId(): String = DeepSeekStatusBarWidget.WIDGET_ID

    override fun getDisplayName(): String = "DeepSeek Status"

    override fun isAvailable(project: Project): Boolean = true

    override fun isEnabledByDefault(): Boolean = true

    override fun canBeEnabledOn(statusBar: StatusBar): Boolean = true

    override fun createWidget(project: Project): StatusBarWidget = DeepSeekStatusBarWidget()

    override fun createWidget(project: Project, coroutineScope: CoroutineScope): StatusBarWidget =
        DeepSeekStatusBarWidget()

    override fun disposeWidget(widget: StatusBarWidget) {
        Disposer.dispose(widget)
    }
}

class DeepSeekStatusBarWidget : StatusBarWidget, StatusBarWidget.TextPresentation, Disposable {
    private val service: DeepSeekStatusService by lazy { service<DeepSeekStatusService>() }
    private val listener: (StatusSnapshot) -> Unit = { refreshUi() }

    private var statusBar: StatusBar? = null
    private var disposed = false
    private var listenerAttached = false

    override fun ID(): String = WIDGET_ID

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        if (!listenerAttached) {
            service.addListener(listener)
            listenerAttached = true
        }
        refreshUi()
    }

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun getText(): String = StatusFormatting.statusBarText(service.currentSnapshot())

    override fun getAlignment(): Float = Component.RIGHT_ALIGNMENT

    override fun getTooltipText(): String = StatusFormatting.tooltipHtml(service.currentSnapshot())

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer { event ->
        val anchor = event.component ?: statusBar?.component ?: return@Consumer
        DeepSeekStatusPopup(service).show(anchor)
    }

    private fun refreshUi() {
        if (disposed) return
        val update = Runnable {
            if (!disposed) statusBar?.updateWidget(WIDGET_ID)
        }
        if (SwingUtilities.isEventDispatchThread()) {
            update.run()
        } else {
            ApplicationManager.getApplication().invokeLater(update)
        }
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        if (listenerAttached) {
            service.removeListener(listener)
            listenerAttached = false
        }
        statusBar = null
    }

    companion object {
        const val WIDGET_ID = "DeepSeekStatusWidget"
    }
}
