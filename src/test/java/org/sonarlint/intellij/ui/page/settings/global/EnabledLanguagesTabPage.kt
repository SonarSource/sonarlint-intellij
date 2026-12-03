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
package org.sonarlint.intellij.ui.page.settings.global

import com.intellij.ui.table.JBTable
import com.intellij.util.ui.UIUtil
import java.awt.Color
import java.awt.Component
import java.awt.event.MouseEvent
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JTable
import org.sonarlint.intellij.config.project.supported.languages.StatusCellRenderer
import org.sonarlint.intellij.fixtures.findComponents
import org.sonarlint.intellij.fixtures.readOnEdt

/** One row of the global **Enabled Languages** table, read from the table that is on screen. */
data class EnabledLanguageRow(
    val name: String,
    val enabled: Boolean,
    val canToggle: Boolean,
    val status: String,
    val statusColor: Color?,
    val pendingStatus: String?,
    val pendingStatusColor: Color?,
    val tooltip: String?,
    val nameColor: Color?,
    val nameAppearsDisabled: Boolean,
    val checkboxAppearsDisabled: Boolean,
    val canRetry: Boolean,
)

/** Page object for the global **Enabled Languages** tab. */
class EnabledLanguagesTabPage internal constructor(
    private val tabContent: Component,
) {

    val disclaimer: String
        get() = readOnEdt {
            tabContent.findComponents<JLabel>()
                .firstOrNull { it.text?.contains("standalone mode") == true }
                ?.text
                ?: error("Standalone mode disclaimer was not found")
        }

    val columnNames: List<String>
        get() = readOnEdt {
            val table = languagesTable()
            (0 until table.columnCount).map { table.getColumnName(it) }
        }

    val rows: List<EnabledLanguageRow>
        get() = readOnEdt { languagesTable().rows() }

    fun row(name: String): EnabledLanguageRow =
        rows.firstOrNull { it.name == name } ?: error("No language row named '$name'. Visible rows: ${rows.map { it.name }}")

    fun setEnabled(name: String, enabled: Boolean) {
        readOnEdt {
            val table = languagesTable()
            val viewRow = table.rowIndex(name)
            val column = table.column(COLUMN_ENABLED)
            check(table.isCellEditable(viewRow, column)) { "$name cannot be toggled" }
            table.setValueAt(enabled, viewRow, column)
        }
    }

    fun clickRetry(name: String) {
        readOnEdt {
            val table = languagesTable()
            table.autoResizeMode = JTable.AUTO_RESIZE_OFF
            val viewRow = table.rowIndex(name)
            val column = table.column(COLUMN_STATUS)
            table.columnModel.getColumn(column).width = 320
            val rect = table.getCellRect(viewRow, column, false)
            val renderer = table.getCellRenderer(viewRow, column) as StatusCellRenderer
            val point = renderer.retryClickPoint(table, table.getValueAt(viewRow, column), false, viewRow, column, rect)
                ?: error("Retry is not shown for $name")
            table.dispatchEvent(
                MouseEvent(table, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0, point.x, point.y, 1, false, MouseEvent.BUTTON1),
            )
        }
    }

    /** Writes the checkbox the way a click would, including on a row the user is not allowed to change. */
    fun attemptSetEnabled(name: String, enabled: Boolean) {
        readOnEdt {
            val table = languagesTable()
            table.setValueAt(enabled, table.rowIndex(name), table.column(COLUMN_ENABLED))
        }
    }

    private fun languagesTable(): JTable =
        tabContent.findComponents<JBTable>().firstOrNull { table ->
            (0 until table.columnCount).any { table.getColumnName(it) == COLUMN_ENABLED }
        } ?: error("Enabled Languages table was not found")
}

private const val COLUMN_ENABLED = "Enabled"
private const val COLUMN_LANGUAGE = "Analysis Type"
private const val COLUMN_STATUS = "Status"

private fun JTable.rows(): List<EnabledLanguageRow> =
    (0 until rowCount).map { viewRow ->
        val nameCell = rendered(viewRow, COLUMN_LANGUAGE)
        val checkbox = rendered(viewRow, COLUMN_ENABLED)
        val statusLabels = rendered(viewRow, COLUMN_STATUS).findComponents<JLabel>()
        val pendingLabel = statusLabels.firstOrNull { it.isVisible && it.text?.trim()?.startsWith("(will be") == true }
        val retryLabel = statusLabels.firstOrNull { it.isVisible && it.name == "retry" }
        val statusLabel = statusLabels.firstOrNull { it !== pendingLabel && it !== retryLabel && !it.text.isNullOrBlank() }
        EnabledLanguageRow(
            name = nameCell.findComponents<JLabel>().firstNotNullOfOrNull { it.text?.takeIf(String::isNotBlank) }.orEmpty(),
            enabled = getValueAt(viewRow, column(COLUMN_ENABLED)) == true,
            canToggle = isCellEditable(viewRow, column(COLUMN_ENABLED)),
            status = statusLabel?.text.orEmpty(),
            statusColor = statusLabel?.foreground,
            pendingStatus = pendingLabel?.text?.trim(),
            pendingStatusColor = pendingLabel?.foreground,
            tooltip = nameCell.findComponents<JComponent>().firstNotNullOfOrNull { it.toolTipText },
            nameColor = nameCell.findComponents<JLabel>().firstOrNull { !it.text.isNullOrBlank() }?.foreground,
            nameAppearsDisabled = nameCell.findComponents<JLabel>().any { label ->
                !label.isEnabled || label.foreground == UIUtil.getLabelDisabledForeground()
            },
            checkboxAppearsDisabled = checkbox is JCheckBox && !checkbox.isEnabled,
            canRetry = retryLabel != null,
        )
    }

private fun JTable.rowIndex(name: String): Int =
    (0 until rowCount).firstOrNull { renderedText(it, COLUMN_LANGUAGE) == name }
        ?: error("No language row named '$name'")

private fun JTable.column(header: String): Int =
    (0 until columnCount).first { getColumnName(it) == header }

private fun JTable.renderedText(viewRow: Int, header: String): String =
    rendered(viewRow, header).findComponents<JLabel>()
        .mapNotNull { it.text?.takeIf(String::isNotBlank) }
        .joinToString("")

private fun JTable.rendered(viewRow: Int, header: String): Component {
    val viewColumn = column(header)
    return prepareRenderer(getCellRenderer(viewRow, viewColumn), viewRow, viewColumn)
}
