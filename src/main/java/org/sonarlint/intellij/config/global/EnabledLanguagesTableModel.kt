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

import java.util.EnumSet
import javax.swing.table.AbstractTableModel
import org.sonarlint.intellij.config.project.supported.languages.LanguageStatusCell
import org.sonarlint.intellij.config.project.supported.languages.PendingLanguageChange
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

/**
 * Rows of the enabled languages tab, with one selection state:
 * - [saved] is the selection in the settings when the tab was loaded. It orders the rows, so that a row does not move
 *   when toggled, and tells which checkboxes are pending changes;
 * - [checked] is what the checkboxes show: the saved selection plus the user's edits. It survives [setStatuses].
 *
 * @param standaloneLanguages languages that standalone mode supports. The other rows are only available in connected mode.
 */
class EnabledLanguagesTableModel(
    private val standaloneLanguages: Set<Language>,
    private val saved: Set<Language>,
) : AbstractTableModel() {

    private val checked: MutableSet<Language> = EnumSet.noneOf(Language::class.java).apply { addAll(saved) }

    private var rows: List<PluginStatusDto> = emptyList()

    enum class Column(val header: String) {
        ENABLED("Enabled"),
        ANALYSIS_TYPE("Analysis Type"),
        STATUS("Status"),
    }

    fun setStatuses(statuses: List<PluginStatusDto>) {
        rows = statuses.sortedWith(
            compareBy<PluginStatusDto> { isConnectedOnly(it) }
                .thenBy { it.language !in saved }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.pluginName.orEmpty() },
        )
        fireTableDataChanged()
    }

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = Column.entries.size

    override fun getColumnName(column: Int): String = Column.entries[column].header

    override fun getColumnClass(columnIndex: Int): Class<*> = when (Column.entries[columnIndex]) {
        Column.ENABLED -> Boolean::class.javaObjectType
        Column.ANALYSIS_TYPE -> PluginStatusDto::class.java
        Column.STATUS -> LanguageStatusCell::class.java
    }

    fun isConnectedOnlyRow(rowIndex: Int): Boolean = isConnectedOnly(rows[rowIndex])

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean {
        return Column.entries[columnIndex] == Column.ENABLED && isToggleable(rows[rowIndex])
    }

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any? {
        val row = rows[rowIndex]
        return when (Column.entries[columnIndex]) {
            Column.ENABLED -> isChecked(row)
            Column.ANALYSIS_TYPE -> row
            Column.STATUS -> statusCell(row)
        }
    }

    override fun setValueAt(aValue: Any?, rowIndex: Int, columnIndex: Int) {
        if (Column.entries[columnIndex] != Column.ENABLED || aValue !is Boolean) {
            return
        }
        val language = rows[rowIndex].language ?: return
        if (!isToggleable(rows[rowIndex])) {
            return
        }
        if (aValue) {
            checked.add(language)
        } else {
            checked.remove(language)
        }
        fireTableRowsUpdated(rowIndex, rowIndex)
    }

    fun selectedLanguages(): Set<Language> {
        val selected = EnumSet.noneOf(Language::class.java)
        selected.addAll(checked)
        rows.filter { isConnectedOnly(it) }.forEach { row -> row.language?.let { selected.remove(it) } }
        return selected
    }

    private fun statusCell(row: PluginStatusDto): LanguageStatusCell {
        if (isConnectedOnly(row)) {
            return LanguageStatusCell(PluginStateDto.DISABLED, label = CONNECTED_ONLY_STATUS, muted = true)
        }
        val state = displayedState(row)
        val label = if (state == PluginStateDto.DOWNLOADING) "Installing..." else null
        return LanguageStatusCell(state, pendingChange(row), label)
    }

    private fun displayedState(row: PluginStatusDto): PluginStateDto {
        val language = row.language
        if (language != null && language !in saved && row.state != PluginStateDto.PREMIUM && row.state != PluginStateDto.UNSUPPORTED) {
            return PluginStateDto.DISABLED
        }
        return row.state
    }

    private fun pendingChange(row: PluginStatusDto): PendingLanguageChange? {
        val language = row.language ?: return null
        val isOn = isChecked(row)
        val wasSaved = language in saved
        return when {
            isOn && !wasSaved -> PendingLanguageChange.WILL_ENABLE
            !isOn && wasSaved -> PendingLanguageChange.WILL_DISABLE
            else -> null
        }
    }

    private fun isChecked(row: PluginStatusDto): Boolean {
        val language = row.language ?: return false
        if (isConnectedOnly(row)) {
            return false
        }
        return language in checked
    }

    private fun isToggleable(row: PluginStatusDto): Boolean {
        return row.language != null && !isConnectedOnly(row) && row.state != PluginStateDto.PREMIUM && row.state != PluginStateDto.UNSUPPORTED
    }

    private fun isConnectedOnly(row: PluginStatusDto): Boolean {
        val language = row.language ?: return false
        return language !in standaloneLanguages
    }

    companion object {
        const val CONNECTED_ONLY_STATUS = "Only with Cloud or Server"
    }
}
