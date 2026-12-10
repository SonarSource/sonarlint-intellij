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

import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.UIUtil
import java.awt.Color
import java.awt.Component
import java.awt.Point
import java.awt.event.MouseEvent
import java.awt.event.MouseListener
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JTable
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

    /** The cursor shown over the table, as one of the [java.awt.Cursor] type constants. */
    val cursorType: Int
        get() = readOnEdt { languagesTable().cursor.type }

    fun clickRetry(name: String) = clickRetry(name, MouseEvent.BUTTON1, clickCount = 1)

    fun rightClickRetry(name: String) = clickRetry(name, MouseEvent.BUTTON3, clickCount = 1)

    /** Sends what a mouse sends for a double click: a click with a count of 1, then another with a count of 2. */
    fun doubleClickRetry(name: String) {
        readOnEdt {
            languagesTable().let {
                // Where Retry was before the first click, since it may be gone for the second one
                val point = it.retryPoint(it.rowIndex(name))
                it.click(point, MouseEvent.BUTTON1, 1)
                it.click(point, MouseEvent.BUTTON1, 2)
            }
        }
    }

    /**
     * Clicks twice where Retry was, one click after the other, as a user who is not fast enough for a double click.
     * @return the row as it was right after the first click, before the backend could push anything
     */
    fun clickRetryTwice(name: String): EnabledLanguageRow {
        val (point, afterFirstClick) = readOnEdt {
            languagesTable().let {
                val point = it.retryPoint(it.rowIndex(name))
                it.click(point, MouseEvent.BUTTON1, 1)
                point to it.rows().first { row -> row.name == name }
            }
        }
        waitOutDoubleClickInterval()
        readOnEdt { languagesTable().click(point, MouseEvent.BUTTON1, 1) }
        return afterFirstClick
    }

    /** The click listener counts clicks itself: a click after the multi-click interval is a new single click. */
    fun waitOutDoubleClickInterval() {
        Thread.sleep(UIUtil.getMultiClickInterval() + 50L)
    }

    /** Clicks the status text of the row, in the same cell as Retry but outside of it. */
    fun clickStatusText(name: String) {
        readOnEdt { languagesTable().let { it.click(it.statusTextPoint(it.rowIndex(name)), MouseEvent.BUTTON1, 1) } }
    }

    fun hoverRetry(name: String) {
        readOnEdt { languagesTable().let { it.dispatch(MouseEvent.MOUSE_MOVED, it.retryPoint(it.rowIndex(name))) } }
    }

    fun hoverStatusText(name: String) {
        readOnEdt { languagesTable().let { it.dispatch(MouseEvent.MOUSE_MOVED, it.statusTextPoint(it.rowIndex(name))) } }
    }

    fun exitTable() {
        readOnEdt { languagesTable().let { it.dispatch(MouseEvent.MOUSE_EXITED, Point(it.width + 1, it.height + 1)) } }
    }

    private fun clickRetry(name: String, button: Int, clickCount: Int) {
        readOnEdt { languagesTable().let { it.click(it.retryPoint(it.rowIndex(name)), button, clickCount) } }
    }

    /** Clicks the "Set up connection" button of the connected mode banner. */
    fun clickSetUpConnection() {
        readOnEdt {
            tabContent.findComponents<JButton>().firstOrNull { it.text == "Set up connection" }?.doClick()
                ?: error("Set up connection button was not found")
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
        val fragments = (rendered(viewRow, COLUMN_STATUS) as SimpleColoredComponent).fragments()
        val pendingFragment = fragments.firstOrNull { it.text.trim().startsWith("(will be") }
        val retryFragment = fragments.firstOrNull { it.tag != null }
        val statusFragment = fragments.firstOrNull { it !== pendingFragment && it !== retryFragment && it.text.isNotBlank() }
        EnabledLanguageRow(
            name = nameCell.findComponents<JLabel>().firstNotNullOfOrNull { it.text?.takeIf(String::isNotBlank) }.orEmpty(),
            enabled = getValueAt(viewRow, column(COLUMN_ENABLED)) == true,
            canToggle = isCellEditable(viewRow, column(COLUMN_ENABLED)),
            status = statusFragment?.text.orEmpty(),
            statusColor = statusFragment?.color,
            pendingStatus = pendingFragment?.text?.trim(),
            pendingStatusColor = pendingFragment?.color,
            tooltip = nameCell.findComponents<JComponent>().firstNotNullOfOrNull { it.toolTipText },
            nameColor = nameCell.findComponents<JLabel>().firstOrNull { !it.text.isNullOrBlank() }?.foreground,
            nameAppearsDisabled = nameCell.findComponents<JLabel>().any { label ->
                !label.isEnabled || label.foreground == UIUtil.getLabelDisabledForeground()
            },
            checkboxAppearsDisabled = checkbox is JCheckBox && !checkbox.isEnabled,
            canRetry = retryFragment != null,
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

private class Fragment(val text: String, val color: Color?, val tag: Any?)

private fun SimpleColoredComponent.fragments(): List<Fragment> {
    val iterator = iterator()
    val fragments = mutableListOf<Fragment>()
    while (iterator.hasNext()) {
        val text = iterator.next()
        fragments += Fragment(text, iterator.textAttributes.fgColor, iterator.tag)
    }
    return fragments
}

/** The point, in table coordinates, of the first pixel of the status cell of [viewRow] that [isWanted] accepts. */
private fun JTable.statusCellPoint(viewRow: Int, what: String, isWanted: (SimpleColoredComponent, Int) -> Boolean): Point {
    val viewColumn = column(COLUMN_STATUS)
    val rect = getCellRect(viewRow, viewColumn, false)
    val renderer = rendered(viewRow, COLUMN_STATUS) as SimpleColoredComponent
    val x = (0 until rect.width).firstOrNull { isWanted(renderer, it) } ?: error("$what is not reachable in the status cell of row $viewRow")
    return Point(rect.x + x, rect.y + rect.height / 2)
}

private fun JTable.retryPoint(viewRow: Int): Point =
    statusCellPoint(viewRow, "Retry") { renderer, x -> renderer.getFragmentTagAt(x) != null }

private fun JTable.statusTextPoint(viewRow: Int): Point =
    statusCellPoint(viewRow, "The status text") { renderer, x -> renderer.findFragmentAt(x) == 0 }

private fun JTable.dispatch(id: Int, point: Point, button: Int = MouseEvent.NOBUTTON, clickCount: Int = 0) {
    val event = MouseEvent(this, id, System.currentTimeMillis(), 0, point.x, point.y, clickCount, false, button)
    when (id) {
        // Swing's tooltip manager would start timers that outlive the test, so only the table's own listeners get the event
        MouseEvent.MOUSE_MOVED -> mouseMotionListeners.filterNot(::isToolTipManager).forEach { it.mouseMoved(event) }
        MouseEvent.MOUSE_EXITED -> mouseListeners.filterNot(::isToolTipManager).forEach { it.mouseExited(event) }
        // The look and feel's handler asks the toolkit for the menu shortcut key, which fails on a headless build agent
        else -> mouseListeners.filterNot(::isToolTipManager).filterNot(::isLookAndFeelHandler).forEach { it.deliver(id, event) }
    }
}

private fun MouseListener.deliver(id: Int, event: MouseEvent) = when (id) {
    MouseEvent.MOUSE_PRESSED -> mousePressed(event)
    MouseEvent.MOUSE_RELEASED -> mouseReleased(event)
    MouseEvent.MOUSE_CLICKED -> mouseClicked(event)
    else -> error("Unsupported mouse event $id")
}

private fun isToolTipManager(listener: Any) = listener.javaClass.name.startsWith("javax.swing.ToolTipManager")

private fun isLookAndFeelHandler(listener: Any) = listener.javaClass.name.startsWith("javax.swing.plaf.")

/** Sends what a mouse sends for a click, since the table reacts to the release of the button. */
private fun JTable.click(point: Point, button: Int, clickCount: Int) {
    dispatch(MouseEvent.MOUSE_PRESSED, point, button, clickCount)
    dispatch(MouseEvent.MOUSE_RELEASED, point, button, clickCount)
    dispatch(MouseEvent.MOUSE_CLICKED, point, button, clickCount)
}
