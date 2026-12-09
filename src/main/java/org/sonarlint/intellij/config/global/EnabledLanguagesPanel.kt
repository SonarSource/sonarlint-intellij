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

import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.table.TableCellRenderer
import org.sonarlint.intellij.config.ConfigurationPanel
import org.sonarlint.intellij.config.project.supported.languages.ConnectedModeBanner
import org.sonarlint.intellij.config.project.supported.languages.LanguageCellRenderer
import org.sonarlint.intellij.config.project.supported.languages.LanguageColumn
import org.sonarlint.intellij.config.languages.PluginStatusModel
import org.sonarlint.intellij.config.languages.StatusCellRenderer
import org.sonarlint.intellij.config.project.supported.languages.applyColumnRenderers
import org.sonarlint.intellij.config.project.supported.languages.configureLanguageStatusTable
import org.sonarlint.intellij.core.EnabledLanguages
import org.sonarlint.intellij.core.LanguageEnablement
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

private val BACKGROUND_COLOR = JBColor(Color(242, 243, 245), Color(49, 52, 56))
private val BORDER_COLOR = JBColor(Color(210, 212, 216), Color(69, 73, 78))
private val LOG = Logger.getInstance(EnabledLanguagesPanel::class.java)
private const val STANDALONE_DISCLAIMER =
    "These settings apply only in standalone mode, when not connected to SonarQube Server or Cloud."

class EnabledLanguagesPanel(
    onSetupConnectedMode: Runnable,
) : ConfigurationPanel<SonarLintGlobalSettings> {

    private val panel = JPanel(BorderLayout())
    private val bannerPanel = ConnectedModeBanner(BACKGROUND_COLOR, BORDER_COLOR) { onSetupConnectedMode.run() }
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
    private val columns = listOf(
        LanguageColumn(EnabledLanguagesTableModel.Column.ENABLED.ordinal, EnabledCheckboxRenderer(), 90),
        LanguageColumn(EnabledLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal, LanguageCellRenderer(), 200),
        LanguageColumn(EnabledLanguagesTableModel.Column.STATUS.ordinal, StatusCellRenderer(), 300),
    )
    private var tableModel = EnabledLanguagesTableModel(EnabledLanguages.supportedLanguagesInStandaloneMode, emptySet())
    private var loaded = false
    private val statuses = PluginStatusModel.standalone { error -> LOG.warn("Failed to fetch plugin statuses", error) }

    init {
        table.model = tableModel
        configureLanguageStatusTable(table)
        applyColumnRenderers(table, columns)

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
        statuses.onChange { showStatuses(it) }
    }

    fun dispose() {
        statuses.dispose()
    }

    override fun getComponent(): JComponent = panel

    override fun isModified(settings: SonarLintGlobalSettings): Boolean {
        if (!loaded) {
            return false
        }
        return tableModel.selectedLanguages() != LanguageEnablement.selection(settings)
    }

    override fun load(settings: SonarLintGlobalSettings) {
        tableModel = EnabledLanguagesTableModel(EnabledLanguages.supportedLanguagesInStandaloneMode, LanguageEnablement.selection(settings))
        // Keep the rows already shown until the fetch refreshes them, so the tab is not empty after Apply or a failed fetch
        showStatuses(statuses.statuses)
        table.model = tableModel
        applyColumnRenderers(table, columns)
        loaded = true
        statuses.refresh()
    }

    override fun save(settings: SonarLintGlobalSettings) {
        LanguageEnablement.select(settings, tableModel.selectedLanguages())
    }

    private fun showStatuses(statuses: List<PluginStatusDto>) {
        bannerPanel.showExtendedLanguages(statuses)
        val standalone = EnabledLanguages.supportedLanguagesInStandaloneMode
        tableModel.setStatuses(statuses.filter { shouldShowLanguage(it, standalone) })
    }

    private fun shouldShowLanguage(status: PluginStatusDto, standalone: Set<Language>): Boolean {
        val language = status.language ?: return false
        if (status.state == PluginStateDto.UNSUPPORTED) {
            return false
        }
        if (status.state != PluginStateDto.PREMIUM) {
            return true
        }
        // The backend reports connected-only languages as premium. Languages outside both catalogs stay hidden.
        return language !in standalone && language in EnabledLanguages.extraEnabledLanguagesInConnectedMode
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
