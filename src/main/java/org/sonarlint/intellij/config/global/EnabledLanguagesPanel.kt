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
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Component
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.table.TableCellRenderer
import org.sonarlint.intellij.config.ConfigurationPanel
import org.sonarlint.intellij.config.languages.ConnectedModeBanner
import org.sonarlint.intellij.config.languages.LanguageCellRenderer
import org.sonarlint.intellij.config.languages.PluginStatusModel
import org.sonarlint.intellij.config.languages.StatusCellRenderer
import org.sonarlint.intellij.config.languages.configureLanguageStatusTable
import org.sonarlint.intellij.core.EnabledLanguages
import org.sonarlint.intellij.core.LanguageEnablement

private val LOG = Logger.getInstance(EnabledLanguagesPanel::class.java)
private const val STANDALONE_DISCLAIMER =
    "These settings apply only in standalone mode, when not connected to SonarQube Server or Cloud."

class EnabledLanguagesPanel(
    onSetupConnectedMode: Runnable,
) : ConfigurationPanel<SonarLintGlobalSettings>, Disposable {

    private val panel = JPanel(BorderLayout())
    private val bannerPanel = ConnectedModeBanner { onSetupConnectedMode.run() }
    private val table = JBTable()
    private val tableModel = EnabledLanguagesTableModel(
        EnabledLanguages.supportedLanguagesInStandaloneMode,
        EnabledLanguages.extraEnabledLanguagesInConnectedMode,
        emptySet(),
    )
    private var loaded = false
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
            cellRenderer = StatusCellRenderer()
            preferredWidth = 300
        }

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
        Disposer.dispose(statuses)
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
