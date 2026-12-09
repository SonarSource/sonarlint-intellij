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
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Color
import javax.swing.Box
import javax.swing.JComponent
import javax.swing.JPanel
import org.sonarlint.intellij.common.ui.SonarLintConsole
import org.sonarlint.intellij.config.ConfigurationPanel
import org.sonarlint.intellij.config.languages.PluginStatusModel
import org.sonarlint.intellij.config.languages.StatusCellRenderer
import org.sonarlint.intellij.config.project.SonarLintProjectSettings
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto

private val BACKGROUND_COLOR = JBColor(Color(49, 52, 56), Color(49, 52, 56))
private val BORDER_COLOR = JBColor(Color(69, 73, 78), Color(69, 73, 78))

class SupportedLanguagesPanel(
    private val project: Project,
    onSetupConnectedMode: () -> Unit,
) : ConfigurationPanel<SonarLintProjectSettings> {

    private val panel = JPanel(BorderLayout())
    private val bannerPanel = ConnectedModeBanner(BACKGROUND_COLOR, BORDER_COLOR, onSetupConnectedMode)
    private val table = JBTable()
    private val columns = listOf(
        LanguageColumn(SupportedLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal, LanguageCellRenderer(), 200),
        LanguageColumn(SupportedLanguagesTableModel.Column.STATUS.ordinal, StatusCellRenderer(), 150),
        LanguageColumn(SupportedLanguagesTableModel.Column.SOURCE.ordinal, SourceCellRenderer(), 200),
    )
    private val tableModel = SupportedLanguagesTableModel(emptyList())
    private val statuses = PluginStatusModel.forProject(
        project,
        onChange = { current -> if (!project.isDisposed) showStatuses(current) },
        onFetchFailure = { error -> SonarLintConsole.get(project).error("Failed to fetch plugin statuses", error) },
    )
    }

    init {
        bannerPanel.isVisible = false
        table.model = tableModel
        configureLanguageStatusTable(table)
        applyColumnRenderers(table, columns)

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
        applyColumnRenderers(table, columns)
    }

}
