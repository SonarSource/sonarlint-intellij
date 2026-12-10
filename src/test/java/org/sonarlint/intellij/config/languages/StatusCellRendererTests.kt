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

import java.awt.Color
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTable
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintLightTests
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto

class StatusCellRendererTests : AbstractSonarLintLightTests() {

    private val table = JTable().apply {
        foreground = Color.BLACK
        selectionForeground = Color.WHITE
    }
    private val renderer = StatusCellRenderer()

    @Test
    fun `colors only the states that mean something and leaves the others with the default foreground`() {
        val foreground = Color.MAGENTA

        assertThat(PluginStateDto.entries.associateWith { statusColor(it, foreground) }.filterValues { it == foreground }.keys)
            .containsExactlyInAnyOrder(PluginStateDto.DISABLED, PluginStateDto.PREMIUM, PluginStateDto.UNSUPPORTED)
    }

    @Test
    fun `renders a status with a dot, its label and its state color`() {
        val labels = render(LanguageStatusCell.Status(PluginStateDto.DOWNLOADING, label = "Installing..."))

        assertThat(labels[0].text).isEqualTo("Installing...")
        assertThat(labels[0].icon).isNotNull
        assertThat(labels[0].foreground).isEqualTo(statusColor(PluginStateDto.DOWNLOADING, Color.BLACK))
        assertThat(labels[1].isVisible).isFalse()
    }

    @Test
    fun `renders a disabled status with the table foreground`() {
        val labels = render(LanguageStatusCell.Status(PluginStateDto.DISABLED))

        assertThat(labels[0].text).isEqualTo("Disabled")
        assertThat(labels[0].foreground).isEqualTo(Color.BLACK)
    }

    @Test
    fun `renders the pending change next to the status`() {
        val labels = render(LanguageStatusCell.Status(PluginStateDto.ACTIVE, pendingChange = PendingLanguageChange.WILL_DISABLE))

        assertThat(labels[1].isVisible).isTrue()
        assertThat(labels[1].text).isEqualTo(" (will be disabled)")
        assertThat(labels[1].foreground).isEqualTo(pendingLanguageChangeColor(PendingLanguageChange.WILL_DISABLE))
    }

    @Test
    fun `renders a muted cell without any pending change`() {
        val labels = render(LanguageStatusCell.Muted("Only with Cloud or Server"))

        assertThat(labels[0].text).isEqualTo("Only with Cloud or Server")
        assertThat(labels[1].isVisible).isFalse()
    }

    @Test
    fun `uses the selection foreground for a selected row`() {
        val labels = render(LanguageStatusCell.Status(PluginStateDto.FAILED, pendingChange = PendingLanguageChange.WILL_ENABLE), isSelected = true)

        assertThat(labels[0].foreground).isEqualTo(Color.WHITE)
        assertThat(labels[1].foreground).isEqualTo(Color.WHITE)
    }

    @Test
    fun `does not keep the previous row text for an unexpected value`() {
        render(LanguageStatusCell.Status(PluginStateDto.ACTIVE, pendingChange = PendingLanguageChange.WILL_ENABLE))

        val labels = render(null)

        assertThat(labels[0].text).isNull()
        assertThat(labels[0].icon).isNull()
        assertThat(labels[1].isVisible).isFalse()
    }

    private fun render(value: Any?, isSelected: Boolean = false): List<JLabel> {
        val cell = renderer.getTableCellRendererComponent(table, value, isSelected, false, 0, 0) as JPanel
        return cell.components.filterIsInstance<JLabel>()
    }
}
