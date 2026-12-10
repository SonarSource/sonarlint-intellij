/*
 * SonarLint for IntelliJ IDEA
 * Copyright (C) SonarSource Sàrl
 * sonarlint@sonarsource.com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this program; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02
 */
package org.sonarlint.intellij.config.global

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Condition
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ClickListener
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.CompletionStage
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.table.TableCellRenderer
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.ConfigurationPanel
import org.sonarlint.intellij.config.languages.ConnectedModeBanner
import org.sonarlint.intellij.config.languages.LanguageCellRenderer
import org.sonarlint.intellij.config.languages.PluginStatusModel
import org.sonarlint.intellij.config.languages.StatusCellRenderer
import org.sonarlint.intellij.config.languages.configureLanguageStatusTable
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.core.EnabledLanguages
import org.sonarlint.intellij.core.LanguageEnablement
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

private val LOG = Logger.getInstance(EnabledLanguagesPanel::class.java)
private const val STANDALONE_DISCLAIMER =
    "These settings apply only in standalone mode, when not connected to SonarQube Server or Cloud."

/**
 * @param onRetry called with the language whose failed analyzer download the user asks to retry. The stage fails when
 *   the request could not be sent, and Retry is then offered again.
 */
class EnabledLanguagesPanel @JvmOverloads constructor(
    onSetupConnectedMode: Runnable,
    private val onRetry: (Language) -> CompletionStage<*> = { getService(BackendService::class.java).retryStandaloneDownload(it) },
) : ConfigurationPanel<SonarLintGlobalSettings>, Disposable {

    private val panel = JPanel(BorderLayout())
    private val bannerPanel = ConnectedModeBanner { onSetupConnectedMode.run() }
    private val table = JBTable()
    private val statusRenderer = StatusCellRenderer()
    private val tableModel = EnabledLanguagesTableModel(
        EnabledLanguages.supportedLanguagesInStandaloneMode,
        EnabledLanguages.extraEnabledLanguagesInConnectedMode,
        emptySet(),
    )
    private var loaded = false
    private var disposed = false
    private val statuses = PluginStatusModel.standalone(
        onChange = { current ->
            tableModel.setStatuses(current)
            bannerPanel.showExtendedLanguages(tableModel.listedStatuses())
        },
        onFetchFailure = { error -> LOG.warn("Failed to fetch plugin statuses", error) },
    )

    init {
        table.model = tableModel
        configureLanguageStatusTable(table)
        table.columnModel.getColumn(EnabledLanguagesTableModel.Column.ENABLED.ordinal).apply {
            cellRenderer = EnabledCheckboxRenderer()
            preferredWidth = 90
        }
        table.columnModel.getColumn(EnabledLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal).apply {
            cellRenderer = LanguageCellRenderer()
            preferredWidth = 200
        }
        table.columnModel.getColumn(EnabledLanguagesTableModel.Column.STATUS.ordinal).apply {
            cellRenderer = statusRenderer
            preferredWidth = 300
        }

        installRetryListeners()

        val scrollPane = JBScrollPane(table)
        val disclaimer = JBLabel(STANDALONE_DISCLAIMER).apply {
            foreground = UIUtil.getLabelForeground()
            alignmentX = Component.LEFT_ALIGNMENT
        }
        bannerPanel.alignmentX = Component.LEFT_ALIGNMENT
        val northPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            add(disclaimer)
            add(Box.createVerticalStrut(JBUI.scale(8)))
            add(bannerPanel)
            add(Box.createVerticalStrut(JBUI.scale(8)))
        }
        panel.add(northPanel, BorderLayout.NORTH)
        panel.add(scrollPane, BorderLayout.CENTER)
        panel.border = JBUI.Borders.empty(8)
    }

    override fun dispose() {
        disposed = true
        Disposer.dispose(statuses)
    }

    private fun installRetryListeners() {
        object : ClickListener() {
            override fun onClick(event: MouseEvent, clickCount: Int): Boolean {
                if (!SwingUtilities.isLeftMouseButton(event) || clickCount != 1) {
                    return false
                }
                val row = retryRowAt(event) ?: return false
                val language = tableModel.retryableLanguageAt(row) ?: return false
                // Retry disappears right away, so that it cannot be clicked again before the backend answers
                tableModel.markRetryRequested(row)
                showHandCursor(false)
                requestRetry(language)
                return true
            }
        }.installOn(table)
        val hover = object : MouseAdapter() {
            override fun mouseMoved(event: MouseEvent) {
                showHandCursor(retryRowAt(event) != null)
            }

            override fun mouseExited(event: MouseEvent) {
                showHandCursor(false)
            }
        }
        table.addMouseListener(hover)
        table.addMouseMotionListener(hover)
    }

    private fun requestRetry(language: Language) {
        try {
            onRetry(language).whenComplete { _, error -> error?.let { retryFailed(language, it) } }
        } catch (e: RuntimeException) {
            retryFailed(language, e)
        }
    }

    private fun retryFailed(language: Language, error: Throwable) {
        LOG.warn("Failed to retry the download of the $language analyzer", error)
        // The request may fail on another thread, and the settings dialog is modal
        ApplicationManager.getApplication().invokeLater({ tableModel.unmarkRetryRequested(language) }, ModalityState.any(), Condition<Any> { disposed })
    }

    private fun showHandCursor(hand: Boolean) {
        val cursor = if (hand) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()
        if (table.cursor != cursor) {
            UIUtil.setCursor(table, cursor)
        }
    }

    /** @return the model row whose Retry link is under the mouse */
    private fun retryRowAt(event: MouseEvent): Int? {
        val viewRow = table.rowAtPoint(event.point)
        val viewColumn = table.columnAtPoint(event.point)
        if (viewRow < 0 || viewColumn < 0 || table.convertColumnIndexToModel(viewColumn) != EnabledLanguagesTableModel.Column.STATUS.ordinal) {
            return null
        }
        val row = table.convertRowIndexToModel(viewRow)
        return row.takeIf { tableModel.retryableLanguageAt(it) != null && statusRenderer.isRetryAt(table, viewRow, viewColumn, event.point) }
    }

    override fun getComponent(): JComponent = panel

    override fun isModified(settings: SonarLintGlobalSettings): Boolean {
        if (!loaded) {
            return false
        }
        return tableModel.selectedLanguages() != LanguageEnablement.selection(settings)
    }

    override fun load(settings: SonarLintGlobalSettings) {
        // The rows already shown stay until the fetch refreshes them, so the tab is not empty after Apply or a failed fetch
        tableModel.reset(LanguageEnablement.selection(settings))
        loaded = true
        statuses.refresh()
    }

    override fun save(settings: SonarLintGlobalSettings) {
        LanguageEnablement.select(settings, tableModel.selectedLanguages())
    }
}

private class EnabledCheckboxRenderer : JCheckBox(), TableCellRenderer {
    init {
        horizontalAlignment = SwingConstants.CENTER
        isOpaque = true
        border = JBUI.Borders.empty(0, 8)
    }

    override fun getTableCellRendererComponent(
        table: JTable,
        value: Any?,
        isSelected: Boolean,
        hasFocus: Boolean,
        row: Int,
        column: Int,
    ): Component {
        this.isSelected = value == true
        isEnabled = table.isCellEditable(row, column)
        background = if (isSelected) table.selectionBackground else table.background
        toolTipText = null
        return this
    }
}
