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

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.table.TableCellRenderer
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto

private val COLOR_GREEN = JBColor(Color(34, 139, 34), Color(80, 200, 80))
private val COLOR_RED = JBColor(Color(180, 30, 30), Color(230, 80, 80))
private val COLOR_GREY = JBColor(Color(120, 120, 120), Color(160, 160, 160))
private val COLOR_YELLOW = JBColor(Color(153, 110, 0), Color(230, 180, 50))
private val COLOR_LINK = JBColor(Color(0x3366CC), Color(0x5897F6))
private val CELL_PADDING = JBUI.Borders.empty(0, 8)
private const val CHIP_SIZE = 8
private const val CHIP_TEXT_GAP = 10

internal fun statusColor(state: PluginStateDto): Color = when (state) {
    PluginStateDto.ACTIVE -> COLOR_GREEN
    PluginStateDto.FAILED -> COLOR_RED
    PluginStateDto.DISABLED -> COLOR_GREY
    else -> COLOR_YELLOW
}

internal fun pendingLanguageChangeColor(change: PendingLanguageChange): Color = when (change) {
    PendingLanguageChange.WILL_ENABLE -> COLOR_GREEN
    PendingLanguageChange.WILL_DISABLE -> COLOR_RED
}

class StatusCellRenderer : TableCellRenderer {

    private val chip = object : JPanel() {
        var color: Color = COLOR_GREY
        init {
            isOpaque = false
            preferredSize = Dimension(JBUI.scale(CHIP_SIZE) + JBUI.scale(CHIP_TEXT_GAP), 0)
        }
        override fun paintComponent(g: Graphics) {
            val size = JBUI.scale(CHIP_SIZE)
            val g2 = g.create() as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = color
            g2.fillOval(0, (height - size) / 2, size, size)
            g2.dispose()
        }
    }

    private val textLabel = JLabel().apply {
        horizontalAlignment = SwingConstants.LEFT
        alignmentY = Component.CENTER_ALIGNMENT
    }

    private val pendingLabel = JLabel().apply {
        horizontalAlignment = SwingConstants.LEFT
        alignmentY = Component.CENTER_ALIGNMENT
        isVisible = false
    }

    private val retryLabel = JLabel("Retry").apply {
        horizontalAlignment = SwingConstants.LEFT
        alignmentY = Component.CENTER_ALIGNMENT
        isVisible = false
        name = "retry"
    }

    private val retryGap = Box.createHorizontalStrut(JBUI.scale(8)).apply { isVisible = false }

    private val textRow = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        isOpaque = false
        add(textLabel)
        add(pendingLabel)
        add(retryGap)
        add(retryLabel)
    }

    private val cell = JPanel(BorderLayout()).apply {
        isOpaque = true
        add(chip, BorderLayout.WEST)
        add(textRow, BorderLayout.CENTER)
    }

    override fun getTableCellRendererComponent(table: JTable, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, column: Int): Component {
        val bg = if (isSelected) table.selectionBackground else table.background
        val fg = if (isSelected) table.selectionForeground else table.foreground

        cell.background = bg
        textLabel.background = bg
        cell.border = CELL_PADDING
        textLabel.toolTipText = null
        chip.isVisible = false
        pendingLabel.isVisible = false
        pendingLabel.text = null
        retryLabel.isVisible = false
        retryGap.isVisible = false

        val status = when (value) {
            is LanguageStatusCell -> value
            is PluginStateDto -> LanguageStatusCell(value)
            else -> null
        }
        if (status != null) {
            val color = when {
                isSelected -> fg
                status.muted -> UIUtil.getLabelDisabledForeground()
                status.state == PluginStateDto.DISABLED -> fg
                else -> statusColor(status.state)
            }
            textLabel.text = status.label ?: status.state.label
            textLabel.foreground = color
            chip.color = color
            chip.isVisible = true
            status.pendingChange?.let { pending ->
                pendingLabel.text = " ${pending.suffix}"
                pendingLabel.foreground = if (isSelected) fg else pendingLanguageChangeColor(pending)
                pendingLabel.isVisible = true
            }
            if (status.retry) {
                retryLabel.foreground = if (isSelected) fg else COLOR_LINK
                retryLabel.font = retryLabel.font.deriveFont(retryLabel.font.style or Font.PLAIN)
                retryGap.isVisible = true
                retryLabel.isVisible = true
            }
        }

        return cell
    }

    /**
     * @return the Retry control bounds in table coordinates, or null when this cell has none
     */
    fun retryBounds(table: JTable, value: Any?, isSelected: Boolean, row: Int, column: Int, cellRect: Rectangle): Rectangle? {
        val component = getTableCellRendererComponent(table, value, isSelected, false, row, column) as JComponent
        val width = cellRect.width.coerceAtLeast(280)
        val height = cellRect.height.coerceAtLeast(table.rowHeight)
        component.setBounds(0, 0, width, height)
        layoutHierarchy(component)
        if (!retryLabel.isVisible || retryLabel.width <= 0 || retryLabel.height <= 0) {
            return null
        }
        val local = SwingUtilities.convertRectangle(retryLabel.parent, retryLabel.bounds, component)
        return Rectangle(cellRect.x + local.x, cellRect.y + local.y, local.width, local.height)
    }

    private fun layoutHierarchy(component: Component) {
        if (component is java.awt.Container) {
            component.doLayout()
            component.components.forEach { layoutHierarchy(it) }
        }
    }

    fun retryClickPoint(table: JTable, value: Any?, isSelected: Boolean, row: Int, column: Int, cellRect: Rectangle): Point? {
        val bounds = retryBounds(table, value, isSelected, row, column, cellRect) ?: return null
        return Point(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2)
    }

}
