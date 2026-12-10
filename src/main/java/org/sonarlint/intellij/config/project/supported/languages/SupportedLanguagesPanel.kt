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
package org.sonarlint.intellij.config.project.supported.languages

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.Box
import javax.swing.JComponent
import javax.swing.JPanel
import org.sonarlint.intellij.common.ui.SonarLintConsole
import org.sonarlint.intellij.config.ConfigurationPanel
import org.sonarlint.intellij.config.languages.ConnectedModeBanner
import org.sonarlint.intellij.config.languages.LanguageCellRenderer
import org.sonarlint.intellij.config.languages.PluginStatusModel
import org.sonarlint.intellij.config.languages.StatusCellRenderer
import org.sonarlint.intellij.config.languages.configureLanguageStatusTable
import org.sonarlint.intellij.config.project.SonarLintProjectSettings
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto

class SupportedLanguagesPanel(
    private val project: Project,
    onSetupConnectedMode: () -> Unit,
) : ConfigurationPanel<SonarLintProjectSettings> {

    private val panel = JPanel(BorderLayout())
    private val bannerPanel = ConnectedModeBanner(onSetupConnectedMode)
    private val table = JBTable()
    private val tableModel = SupportedLanguagesTableModel(emptyList())
    private val statuses = PluginStatusModel.forProject(
        project,
        onChange = { current -> if (!project.isDisposed) showStatuses(current) },
        onFetchFailure = { error -> SonarLintConsole.get(project).error("Failed to fetch plugin statuses", error) },
    )

    init {
        bannerPanel.isVisible = false
        table.model = tableModel
        configureLanguageStatusTable(table)
        table.columnModel.getColumn(SupportedLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal).apply {
            cellRenderer = LanguageCellRenderer()
            preferredWidth = 200
        }
        table.columnModel.getColumn(SupportedLanguagesTableModel.Column.STATUS.ordinal).apply {
            cellRenderer = StatusCellRenderer()
            preferredWidth = 150
        }
        table.columnModel.getColumn(SupportedLanguagesTableModel.Column.SOURCE.ordinal).apply {
            cellRenderer = SourceCellRenderer()
            preferredWidth = 200
        }

        val scrollPane = JBScrollPane(table)
        // Wrap banner + gap in a dedicated panel so the table gets proper breathing room
        val northPanel = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(bannerPanel, BorderLayout.CENTER)
            add(Box.createVerticalStrut(JBUI.scale(8)), BorderLayout.SOUTH)
        }
        panel.add(northPanel, BorderLayout.NORTH)
        panel.add(scrollPane, BorderLayout.CENTER)
        panel.border = JBUI.Borders.empty(8)
    }

    fun dispose() {
        Disposer.dispose(statuses)
    }

    override fun getComponent(): JComponent = panel

    override fun isModified(settings: SonarLintProjectSettings): Boolean = false

    override fun save(settings: SonarLintProjectSettings) {
        // read-only panel
    }

    override fun load(settings: SonarLintProjectSettings) {
        bannerPanel.isVisible = !settings.isBound
        statuses.refresh()
    }

    private fun showStatuses(statuses: List<PluginStatusDto>) {
        bannerPanel.showExtendedLanguages(statuses)
        val visible = statuses.filter { it.state != PluginStateDto.UNSUPPORTED && it.state != PluginStateDto.PREMIUM }
        tableModel.setStatuses(visible)
    }

}
