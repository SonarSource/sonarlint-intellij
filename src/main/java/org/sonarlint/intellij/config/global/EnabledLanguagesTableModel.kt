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
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.ArtifactSourceDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class EnabledLanguagesTableModel(
    statuses: List<PluginStatusDto>,
    private val baseline: Set<Language>,
    private val selectedAtBuild: Set<Language>,
    standaloneCatalog: Set<Language>? = null,
) : AbstractTableModel() {

    private val standaloneLanguages: Set<Language> = standaloneCatalog ?: EnumSet.allOf(Language::class.java)

    private val rows: List<PluginStatusDto> = statuses.sortedWith(
        compareBy<PluginStatusDto> { isConnectedOnly(it) }
            .thenBy { it.language !in selectedAtBuild }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.pluginName.orEmpty() },
    )

    enum class Column(val header: String) {
        ENABLED("Enabled"),
        ANALYSIS_TYPE("Analysis Type"),
        STATUS("Status"),
    }

    private val pendingEnabled = mutableMapOf<Language, Boolean>()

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
        pendingEnabled[language] = aValue
        fireTableRowsUpdated(rowIndex, rowIndex)
    }

    fun selectedLanguages(): Set<Language> {
        val selected = EnumSet.noneOf(Language::class.java)
        selected.addAll(baseline)
        rows.forEach { row ->
            val language = row.language ?: return@forEach
            if (isChecked(row)) {
                selected.add(language)
            } else {
                selected.remove(language)
            }
        }
        return selected
    }

    private fun statusCell(row: PluginStatusDto): LanguageStatusCell {
        if (isConnectedOnly(row)) {
            return LanguageStatusCell(PluginStateDto.DISABLED, label = CONNECTED_ONLY_STATUS, muted = true)
        }
        val state = displayedState(row)
        val label = if (state == PluginStateDto.DOWNLOADING) "Installing..." else null
        val retry = state == PluginStateDto.FAILED && row.source == ArtifactSourceDto.ON_DEMAND
        return LanguageStatusCell(state, pendingChange(row), label, retry)
    }

    private fun displayedState(row: PluginStatusDto): PluginStateDto {
        val language = row.language
        if (language != null && language !in selectedAtBuild && row.state != PluginStateDto.PREMIUM && row.state != PluginStateDto.UNSUPPORTED) {
            return PluginStateDto.DISABLED
        }
        return row.state
    }

    private fun pendingChange(row: PluginStatusDto): PendingLanguageChange? {
        val language = row.language ?: return null
        val checked = isChecked(row)
        val saved = language in selectedAtBuild
        return when {
            checked && !saved -> PendingLanguageChange.WILL_ENABLE
            !checked && saved -> PendingLanguageChange.WILL_DISABLE
            else -> null
        }
    }

    private fun isChecked(row: PluginStatusDto): Boolean {
        val language = row.language ?: return false
        if (isConnectedOnly(row)) {
            return false
        }
        pendingEnabled[language]?.let { return it }
        return language in baseline
    }

    fun currentStatuses(): List<PluginStatusDto> = rows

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
