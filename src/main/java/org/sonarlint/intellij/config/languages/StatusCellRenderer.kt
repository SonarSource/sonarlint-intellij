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
package org.sonarlint.intellij.config.languages

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.SwingConstants
import javax.swing.table.TableCellRenderer
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto

private val COLOR_GREEN = JBColor(Color(34, 139, 34), Color(80, 200, 80))
private val COLOR_BLUE = JBColor(Color(30, 100, 200), Color(100, 160, 255))
private val COLOR_RED = JBColor(Color(180, 30, 30), Color(230, 80, 80))
private val COLOR_YELLOW = JBColor(Color(153, 110, 0), Color(230, 180, 50))
private const val DOT_SIZE = 8
private const val DOT_TEXT_GAP = 10

internal fun statusColor(state: PluginStateDto, defaultForeground: Color): Color = when (state) {
    PluginStateDto.ACTIVE -> COLOR_GREEN
    // Synced from the server and ready to use, so it must not look in progress.
    PluginStateDto.SYNCED -> COLOR_BLUE
    PluginStateDto.FAILED -> COLOR_RED
    PluginStateDto.DOWNLOADING -> COLOR_YELLOW
    PluginStateDto.DISABLED, PluginStateDto.PREMIUM, PluginStateDto.UNSUPPORTED -> defaultForeground
}

internal fun pendingLanguageChangeColor(change: PendingLanguageChange): Color = when (change) {
    PendingLanguageChange.WILL_ENABLE -> COLOR_GREEN
    PendingLanguageChange.WILL_DISABLE -> COLOR_RED
}

/** Scales when painted and measured, so that it follows the IDE moving between displays with different DPIs. */
private class DotIcon(var color: Color) : Icon {
    override fun getIconWidth(): Int = JBUI.scale(DOT_SIZE)

    override fun getIconHeight(): Int = JBUI.scale(DOT_SIZE)

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = color
            g2.fillOval(x, y, iconWidth, iconHeight)
        } finally {
            g2.dispose()
        }
    }
}

class StatusCellRenderer : TableCellRenderer {

    private val dot = DotIcon(JBColor.GRAY)

    private val textLabel = JLabel().apply {
        horizontalAlignment = SwingConstants.LEFT
    }

    private val pendingLabel = JLabel().apply {
        horizontalAlignment = SwingConstants.LEFT
        isVisible = false
    }

    private val cell = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        isOpaque = true
        add(textLabel)
        add(pendingLabel)
    }

    override fun getTableCellRendererComponent(table: JTable, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, column: Int): Component {
        val bg = if (isSelected) table.selectionBackground else table.background
        val fg = if (isSelected) table.selectionForeground else table.foreground

        cell.background = bg
        cell.border = JBUI.Borders.empty(0, 8)
        textLabel.toolTipText = null
        textLabel.text = null
        textLabel.icon = null
        pendingLabel.isVisible = false
        pendingLabel.text = null

        if (value is LanguageStatusCell) {
            val color = when {
                isSelected -> fg
                else -> when (value) {
                    is LanguageStatusCell.Muted -> UIUtil.getLabelDisabledForeground()
                    is LanguageStatusCell.Status -> statusColor(value.state, fg)
                }
            }
            dot.color = color
            textLabel.text = value.label
            textLabel.foreground = color
            textLabel.icon = dot
            textLabel.iconTextGap = JBUI.scale(DOT_TEXT_GAP)
            if (value is LanguageStatusCell.Status) {
                value.pendingChange?.let { pending ->
                    pendingLabel.text = " ${pending.suffix}"
                    pendingLabel.foreground = if (isSelected) fg else pendingLanguageChangeColor(pending)
                    pendingLabel.isVisible = true
                }
            }
        }

        return cell
    }

}
