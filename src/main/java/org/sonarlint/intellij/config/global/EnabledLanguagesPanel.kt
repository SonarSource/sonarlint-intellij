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

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.util.messages.MessageBusConnection
import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.HyperlinkLabel
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.util.EnumSet
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.Box
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.table.TableCellRenderer
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.ConfigurationPanel
import org.sonarlint.intellij.config.project.supported.languages.LanguageCellRenderer
import org.sonarlint.intellij.config.project.supported.languages.LanguageStatusCell
import org.sonarlint.intellij.config.project.supported.languages.StatusCellRenderer
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.core.EnabledLanguages
import org.sonarlint.intellij.documentation.SonarLintDocumentation
import org.sonarlint.intellij.messages.PLUGIN_STATUS_CHANGE_TOPIC
import org.sonarlint.intellij.messages.PluginStatusChangeListener
import org.sonarlint.intellij.messages.mergePluginStatuses
import org.sonarlint.intellij.messages.onPluginStatusUiThread
import org.sonarlint.intellij.telemetry.SonarLintTelemetry
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

private val BACKGROUND_COLOR = JBColor(Color(49, 52, 56), Color(49, 52, 56))
private val BORDER_COLOR = JBColor(Color(69, 73, 78), Color(69, 73, 78))
private val LOG = Logger.getInstance(EnabledLanguagesPanel::class.java)
private const val STANDALONE_DISCLAIMER =
    "These settings apply only in standalone mode, when not connected to SonarQube Server or Cloud."

class EnabledLanguagesPanel(
    private val onSetupConnectedMode: Runnable,
) : ConfigurationPanel<SonarLintGlobalSettings> {

    private val panel = JPanel(BorderLayout())
    private val bannerPanel = JPanel(BorderLayout())
    private val table = object : JBTable() {
        override fun prepareRenderer(renderer: TableCellRenderer, row: Int, column: Int): Component {
            // Renderers are reused. A connected-only row leaves the component disabled, so restore it before the next cell.
            if (renderer is JComponent) {
                renderer.isEnabled = true
            }
            val component = super.prepareRenderer(renderer, row, column)
            if (!isRowSelected(row) && (component is JLabel || component is JCheckBox)) {
                val cell = component as JComponent
                if (isConnectedOnly(row)) {
                    cell.isEnabled = false
                    cell.foreground = UIUtil.getLabelDisabledForeground()
                } else {
                    cell.isEnabled = true
                    cell.foreground = foreground
                }
            }
            return component
        }

        private fun isConnectedOnly(viewRow: Int): Boolean {
            val languages = model as? EnabledLanguagesTableModel ?: return false
            return languages.isConnectedOnlyRow(convertRowIndexToModel(viewRow))
        }
    }
    private var tableModel = EnabledLanguagesTableModel(emptyList(), emptySet(), emptySet(), EnabledLanguages.supportedLanguagesInStandaloneMode)
    private var baseline = emptySet<Language>()
    private var selectedAtBuild = emptySet<Language>()
    private var loaded = false
    private var disposed = false
    private var statusGeneration = 0
    private val statusChanges: MessageBusConnection = ApplicationManager.getApplication().messageBus.connect()
    private val extendedLangLabel = JBLabel("<html><u>extended language support</u></html>").apply {
        foreground = UIUtil.getLabelForeground()
    }

    init {
        buildBanner()
        buildTable()
        installRetryListener()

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
        statusChanges.subscribe(PLUGIN_STATUS_CHANGE_TOPIC, PluginStatusChangeListener { configScopeId, statuses ->
            // A project notification can describe a connected-mode snapshot. This tab shows standalone statuses only.
            if (configScopeId != null) {
                return@PluginStatusChangeListener
            }
            onPluginStatusUiThread {
                if (disposed) {
                    return@onPluginStatusUiThread
                }
                statusGeneration++
                showStatuses(mergePluginStatuses(tableModel.currentStatuses(), statuses))
            }
        })
    }

    fun dispose() {
        disposed = true
        statusChanges.disconnect()
    }

    private fun buildBanner() {
        bannerPanel.background = BACKGROUND_COLOR
        bannerPanel.border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(BORDER_COLOR),
            JBUI.Borders.empty(10, 14)
        )
        bannerPanel.layout = GridBagLayout()
        val gbc = GridBagConstraints().apply {
            gridx = 0
            anchor = GridBagConstraints.WEST
            fill = GridBagConstraints.HORIZONTAL
            weightx = 1.0
        }

        val titleLabel = JBLabel("Get more from your analysis").apply {
            foreground = UIUtil.getLabelForeground()
            font = font.deriveFont(Font.BOLD)
        }
        gbc.gridy = 0
        gbc.insets = JBUI.insetsBottom(4)
        bannerPanel.add(titleLabel, gbc)

        val descRow = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply { isOpaque = false }
        descRow.add(JBLabel("Connect to ").apply { foreground = UIUtil.getLabelForeground() })
        descRow.add(HyperlinkLabel("SonarQube Server or Cloud").apply {
            addHyperlinkListener { BrowserUtil.browse(SonarLintDocumentation.Intellij.CONNECTED_MODE_LINK) }
        })
        descRow.add(JBLabel(" to unlock ").apply { foreground = UIUtil.getLabelForeground() })
        descRow.add(extendedLangLabel)
        descRow.add(JBLabel(" and advanced security rules for your existing code.").apply {
            foreground = UIUtil.getLabelForeground()
        })

        gbc.gridy = 1
        gbc.insets = JBUI.insetsBottom(8)
        bannerPanel.add(descRow, gbc)

        val setupButton = JButton("Set up connection").apply {
            addActionListener {
                getService(SonarLintTelemetry::class.java).supportedLanguagesPanelCtaClicked()
                onSetupConnectedMode.run()
            }
        }
        gbc.gridy = 2
        gbc.fill = GridBagConstraints.NONE
        gbc.insets = JBUI.emptyInsets()
        bannerPanel.add(setupButton, gbc)
    }

    private fun buildTable() {
        table.model = tableModel
        table.rowHeight = 26
        table.setShowGrid(false)
        table.intercellSpacing = JBUI.emptySize()
        table.tableHeader.reorderingAllowed = false
        applyColumnRenderers()
    }

    private fun installRetryListener() {
        val listener = object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                retryLanguageAt(event)?.let { getService(BackendService::class.java).retryDownload(it) }
            }

            override fun mouseMoved(event: MouseEvent) {
                table.cursor = if (retryLanguageAt(event) != null) {
                    Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                } else {
                    Cursor.getDefaultCursor()
                }
            }
        }
        table.addMouseListener(listener)
        table.addMouseMotionListener(listener)
    }

    private fun retryLanguageAt(event: MouseEvent): Language? {
        val viewRow = table.rowAtPoint(event.point)
        val viewColumn = table.columnAtPoint(event.point)
        if (viewRow < 0 || viewColumn < 0) {
            return null
        }
        if (table.convertColumnIndexToModel(viewColumn) != EnabledLanguagesTableModel.Column.STATUS.ordinal) {
            return null
        }
        val modelRow = table.convertRowIndexToModel(viewRow)
        val cell = table.model.getValueAt(modelRow, EnabledLanguagesTableModel.Column.STATUS.ordinal) as? LanguageStatusCell
        if (cell?.retry != true) {
            return null
        }
        val renderer = table.getCellRenderer(viewRow, viewColumn) as? StatusCellRenderer ?: return null
        val rect = table.getCellRect(viewRow, viewColumn, false)
        val bounds = renderer.retryBounds(table, table.getValueAt(viewRow, viewColumn), table.isRowSelected(viewRow), viewRow, viewColumn, rect)
            ?: return null
        if (!bounds.contains(event.point)) {
            return null
        }
        return (table.model.getValueAt(modelRow, EnabledLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal) as? PluginStatusDto)?.language
    }

    private fun applyColumnRenderers() {
        val cm = table.columnModel
        cm.getColumn(EnabledLanguagesTableModel.Column.ENABLED.ordinal).apply {
            cellRenderer = EnabledCheckboxRenderer()
            preferredWidth = 90
        }
        cm.getColumn(EnabledLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal).apply {
            cellRenderer = LanguageCellRenderer()
            preferredWidth = 200
        }
        cm.getColumn(EnabledLanguagesTableModel.Column.STATUS.ordinal).apply {
            cellRenderer = StatusCellRenderer()
            preferredWidth = 300
        }
    }

    override fun getComponent(): JComponent = panel

    override fun isModified(settings: SonarLintGlobalSettings): Boolean {
        if (!loaded) {
            return false
        }
        return tableModel.selectedLanguages() != effectiveEnabledLanguages(settings)
    }

    override fun load(settings: SonarLintGlobalSettings) {
        baseline = effectiveEnabledLanguages(settings)
        selectedAtBuild = baseline
        tableModel = EnabledLanguagesTableModel(emptyList(), baseline, selectedAtBuild, EnabledLanguages.supportedLanguagesInStandaloneMode)
        table.model = tableModel
        loaded = true
        fetchAndRefreshStatuses()
    }

    override fun save(settings: SonarLintGlobalSettings) {
        val selected = EnumSet.noneOf(Language::class.java)
        selected.addAll(tableModel.selectedLanguages())
        selected.retainAll(EnabledLanguages.supportedLanguagesInStandaloneMode)
        if (selected == EnabledLanguages.defaultEnabledLanguages()) {
            settings.isEnabledLanguagesCustomized = false
            settings.enabledLanguageNames = emptyList()
        } else {
            settings.enabledLanguages = selected
        }
    }

    private fun fetchAndRefreshStatuses() {
        val generation = ++statusGeneration
        getService(BackendService::class.java).getStandalonePluginStatuses()
            .thenAccept { response ->
                val premiumLanguages = response.pluginStatuses
                    .filter { it.state == PluginStateDto.PREMIUM }
                    .mapNotNull { it.pluginName }
                    .sorted()
                    .joinToString(", ")
                onPluginStatusUiThread {
                    if (disposed) {
                        return@onPluginStatusUiThread
                    }
                    if (premiumLanguages.isNotEmpty()) {
                        extendedLangLabel.toolTipText = premiumLanguages
                    }
                    // A status push that arrived while this request was in flight is newer and wins per language.
                    val statuses = if (generation == statusGeneration) {
                        response.pluginStatuses
                    } else {
                        mergePluginStatuses(response.pluginStatuses, tableModel.currentStatuses())
                    }
                    showStatuses(statuses)
                }
            }
            .exceptionally { error ->
                LOG.warn("Failed to fetch plugin statuses", error)
                null
            }
    }

    private fun showStatuses(statuses: List<PluginStatusDto>) {
        val standalone = EnabledLanguages.supportedLanguagesInStandaloneMode
        val visible = statuses.filter { shouldShowLanguage(it, standalone) }
        val selection = tableModel.selectedLanguages()
        tableModel = EnabledLanguagesTableModel(visible, selection, selectedAtBuild, standalone)
        table.model = tableModel
        applyColumnRenderers()
    }

    private fun effectiveEnabledLanguages(settings: SonarLintGlobalSettings): Set<Language> {
        if (!settings.isEnabledLanguagesCustomized) {
            return EnabledLanguages.defaultEnabledLanguages()
        }
        val enabled = EnumSet.noneOf(Language::class.java)
        enabled.addAll(settings.enabledLanguages)
        enabled.retainAll(EnabledLanguages.supportedLanguagesInStandaloneMode)
        return enabled
    }

    private fun shouldShowLanguage(status: PluginStatusDto, standalone: Set<Language>): Boolean {
        val language = status.language ?: return false
        if (status.state == PluginStateDto.UNSUPPORTED) {
            return false
        }
        if (language !in standalone) {
            return true
        }
        return status.state != PluginStateDto.PREMIUM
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
        isEnabled = true
        background = if (isSelected) table.selectionBackground else table.background
        toolTipText = null
        return this
    }
}
