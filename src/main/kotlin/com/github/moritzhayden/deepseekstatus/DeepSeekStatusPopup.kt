package com.github.moritzhayden.deepseekstatus

import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JComponent
import javax.swing.JScrollPane
import javax.swing.ScrollPaneConstants
import javax.swing.SwingConstants
import javax.swing.table.DefaultTableModel

class DeepSeekStatusPopup(
    private val service: DeepSeekStatusService
) {
    fun show(anchor: Component) {
        val panel = DeepSeekPopupPanel(service)
        val popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(panel, panel.preferredFocusableComponent)
            .setTitle("DeepSeek Status")
            .setResizable(false)
            .setMovable(true)
            .setFocusable(true)
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .setCancelOnOtherWindowOpen(true)
            .setLocateWithinScreenBounds(true)
            .setShowBorder(true)
            .createPopup()

        val listener: (StatusSnapshot) -> Unit = { snapshot -> panel.applySnapshot(snapshot) }
        service.addListener(listener)
        popup.addListener(object : JBPopupListener {
            override fun onClosed(event: LightweightWindowEvent) {
                service.removeListener(listener)
            }
        })
        panel.applySnapshot(service.currentSnapshot())
        popup.showUnderneathOf(anchor)
    }
}

private class DeepSeekPopupPanel(
    private val service: DeepSeekStatusService
) : JPanel(BorderLayout()) {
    private val headerComponent = SimpleColoredComponent()
    private val countdownLabel = JLabel()
    private val holidayComponent = SimpleColoredComponent()
    private val ratesTitleLabel = JLabel()
    private val tableModel = DefaultTableModel(
        arrayOf("Model", "Input (cache miss)", "Input (cache hit)", "Output"),
        0
    )
    private val ratesTable = JBTable(tableModel)
    private val balanceStatusComponent = SimpleColoredComponent()
    private val balanceDetailsLabel = JLabel()
    private val refreshButton = JButton("Refresh Now")

    val preferredFocusableComponent: JComponent
        get() = refreshButton

    init {
        border = JBUI.Borders.empty(12)
        background = JBUI.CurrentTheme.Popup.BACKGROUND

        val content = JPanel()
        content.isOpaque = false
        content.layout = BoxLayout(content, BoxLayout.Y_AXIS)

        headerComponent.isOpaque = false
        headerComponent.alignmentX = Component.LEFT_ALIGNMENT
        content.add(headerComponent)
        content.add(Box.createVerticalStrut(JBUI.scale(4)))

        countdownLabel.alignmentX = Component.LEFT_ALIGNMENT
        content.add(countdownLabel)
        content.add(Box.createVerticalStrut(JBUI.scale(4)))

        holidayComponent.isOpaque = false
        holidayComponent.alignmentX = Component.LEFT_ALIGNMENT
        content.add(holidayComponent)
        content.add(Box.createVerticalStrut(JBUI.scale(10)))

        ratesTitleLabel.alignmentX = Component.LEFT_ALIGNMENT
        content.add(ratesTitleLabel)
        content.add(Box.createVerticalStrut(JBUI.scale(4)))

        ratesTable.isFocusable = false
        ratesTable.tableHeader.reorderingAllowed = false
        ratesTable.rowSelectionAllowed = false
        ratesTable.columnSelectionAllowed = false
        ratesTable.cellSelectionEnabled = false
        ratesTable.setShowGrid(false)
        ratesTable.rowHeight = JBUI.scale(22)
        val scrollPane = JScrollPane(
            ratesTable,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        )
        scrollPane.alignmentX = Component.LEFT_ALIGNMENT
        scrollPane.preferredSize = Dimension(JBUI.scale(540), JBUI.scale(74))
        scrollPane.maximumSize = Dimension(JBUI.scale(540), JBUI.scale(74))
        content.add(scrollPane)
        content.add(Box.createVerticalStrut(JBUI.scale(10)))

        balanceStatusComponent.isOpaque = false
        balanceStatusComponent.alignmentX = Component.LEFT_ALIGNMENT
        content.add(balanceStatusComponent)
        balanceDetailsLabel.alignmentX = Component.LEFT_ALIGNMENT
        content.add(balanceDetailsLabel)

        add(content, BorderLayout.CENTER)

        val buttonRow = JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0))
        buttonRow.isOpaque = false
        refreshButton.addActionListener {
            refreshButton.isEnabled = false
            refreshButton.text = "Refreshing…"
            service.refreshNow()
        }
        buttonRow.add(refreshButton)
        add(buttonRow, BorderLayout.SOUTH)
    }

    fun applySnapshot(snapshot: StatusSnapshot) {
        val pricing = snapshot.pricing

        headerComponent.clear()
        val periodColor = if (pricing.period == RatePeriod.PEAK) {
            JBColor(Color(0xB45309), Color(0xFBBF24))
        } else {
            JBColor(Color(0x15803D), Color(0x4ADE80))
        }
        headerComponent.append(
            StatusFormatting.periodHeadline(pricing.period),
            SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, periodColor)
        )
        headerComponent.append("  —  ${StatusFormatting.reasonText(pricing)}", SimpleTextAttributes.REGULAR_ATTRIBUTES)

        val countdown = StatusFormatting.formatCountdown(pricing.nextTransition, snapshot.instant)
        countdownLabel.text = "Next ${pricing.nextPeriod.label} in $countdown " +
            "(${StatusFormatting.formatTimestamp(pricing.nextTransition)})"

        holidayComponent.clear()
        holidayComponent.append("Holiday data: ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        holidayComponent.append(
            StatusFormatting.holidayStatusText(snapshot.holidayStatus),
            SimpleTextAttributes.GRAYED_ATTRIBUTES
        )

        ratesTitleLabel.text = "Active rates (USD / 1M tokens) — ${StatusFormatting.periodHeadline(pricing.period)}"
        tableModel.rowCount = 0
        for (model in pricing.models) {
            val rates = model.ratesFor(pricing.period)
            tableModel.addRow(
                arrayOf(
                    model.id,
                    StatusFormatting.formatUsdRate(rates.inputCacheMiss),
                    StatusFormatting.formatUsdRate(rates.inputCacheHit),
                    StatusFormatting.formatUsdRate(rates.output)
                )
            )
        }
        val columnModel = ratesTable.columnModel
        if (columnModel.columnCount >= 4) {
            columnModel.getColumn(0).preferredWidth = JBUI.scale(140)
            columnModel.getColumn(1).preferredWidth = JBUI.scale(140)
            columnModel.getColumn(2).preferredWidth = JBUI.scale(135)
            columnModel.getColumn(3).preferredWidth = JBUI.scale(110)
        }

        renderBalance(snapshot)

        refreshButton.isEnabled = !snapshot.balanceFetchInProgress
        refreshButton.text = if (snapshot.balanceFetchInProgress) "Refreshing…" else "Refresh Now"
    }

    private fun renderBalance(snapshot: StatusSnapshot) {
        balanceStatusComponent.clear()
        balanceDetailsLabel.text = ""

        when (val balance = snapshot.balance) {
            BalanceState.NotConfigured -> {
                balanceStatusComponent.append(
                    "Balance: not configured — add an API key in Settings > Tools > DeepSeek Status.",
                    SimpleTextAttributes.GRAYED_ATTRIBUTES
                )
            }
            is BalanceState.Loading -> {
                val previousText = StatusFormatting.primaryBalanceText(balance.previous)
                if (previousText != null) {
                    balanceStatusComponent.append("Balance: refreshing… ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    balanceStatusComponent.append(previousText, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                    balanceDetailsLabel.text = "Last fetched ${StatusFormatting.formatTimestamp(balance.previousFetchedAt)}"
                } else {
                    balanceStatusComponent.append("Balance: loading…", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            }
            is BalanceState.Available -> {
                val summary = StatusFormatting.primaryBalanceText(balance.infos) ?: "no balances reported"
                balanceStatusComponent.append("Balance: ", SimpleTextAttributes.REGULAR_ATTRIBUTES)
                balanceStatusComponent.append(summary, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                balanceStatusComponent.append(
                    if (balance.isAvailable) "  ·  Account available" else "  ·  Account unavailable",
                    if (balance.isAvailable) SimpleTextAttributes.GRAYED_ATTRIBUTES else SimpleTextAttributes.ERROR_ATTRIBUTES
                )
                val details = buildList {
                    add("Updated ${StatusFormatting.formatTimestamp(balance.fetchedAt)}")
                    for (info in balance.infos) {
                        add(
                            "${info.currency}: total ${StatusFormatting.formatMoney(info.totalBalance, info.currency)}, " +
                                "topped up ${StatusFormatting.formatMoney(info.toppedUpBalance, info.currency)}, " +
                                "granted ${StatusFormatting.formatMoney(info.grantedBalance, info.currency)}"
                        )
                    }
                }
                balanceDetailsLabel.text = htmlLines(details)
            }
            is BalanceState.Failed -> {
                balanceStatusComponent.append(balance.error.userMessage, SimpleTextAttributes.ERROR_ATTRIBUTES)
                if (balance.lastKnown.isNotEmpty()) {
                    val lines = buildList {
                        add("Last known balance (stale, fetched ${StatusFormatting.formatTimestamp(balance.lastKnownFetchedAt)}):")
                        for (info in balance.lastKnown) {
                            add(
                                "${info.currency}: ${StatusFormatting.formatMoney(info.totalBalance, info.currency)} " +
                                    "(topped up ${StatusFormatting.formatMoney(info.toppedUpBalance, info.currency)}, " +
                                    "granted ${StatusFormatting.formatMoney(info.grantedBalance, info.currency)})"
                            )
                        }
                    }
                    balanceDetailsLabel.text = htmlLines(lines)
                }
            }
        }
    }

    private fun htmlLines(lines: List<String>): String =
        "<html>" + lines.joinToString("<br>") { StatusFormatting.escapeHtml(it) } + "</html>"
}
