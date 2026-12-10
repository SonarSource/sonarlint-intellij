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

import javax.swing.table.AbstractTableModel
import org.sonarlint.intellij.config.languages.LanguageStatusCell
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.ArtifactSourceDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto

class SupportedLanguagesTableModel(private var rows: List<PluginStatusDto>) : AbstractTableModel() {

    enum class Column(val header: String) {
        ANALYSIS_TYPE("Analysis Type"),
        STATUS("Status"),
        SOURCE("Source"),
    }

    fun setStatuses(statuses: List<PluginStatusDto>) {
        rows = statuses
        fireTableDataChanged()
    }

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = Column.values().size

    override fun getColumnName(column: Int): String = Column.values()[column].header

    override fun getColumnClass(columnIndex: Int): Class<*> = when (Column.values()[columnIndex]) {
        Column.ANALYSIS_TYPE -> PluginStatusDto::class.java
        Column.STATUS -> LanguageStatusCell::class.java
        Column.SOURCE -> ArtifactSourceDto::class.java
    }

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = false

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any? {
        val row = rows[rowIndex]
        return when (Column.values()[columnIndex]) {
            Column.ANALYSIS_TYPE -> row
            Column.STATUS -> LanguageStatusCell.Status(row.state)
            Column.SOURCE -> row.source ?: ArtifactSourceDto.EMBEDDED
        }
    }

    fun getRow(rowIndex: Int): PluginStatusDto = rows[rowIndex]

}
