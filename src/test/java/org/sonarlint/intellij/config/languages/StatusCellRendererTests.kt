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

import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import java.awt.Color
import java.awt.Point
import javax.swing.JTable
import javax.swing.table.DefaultTableModel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintLightTests
import org.sonarlint.intellij.fixtures.readOnEdt
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto

class StatusCellRendererTests : AbstractSonarLintLightTests() {

    // Swing components scale their sizes, which needs the EDT
    private val table by lazy {
        readOnEdt {
            JTable().apply {
                foreground = Color.BLACK
                selectionForeground = Color.WHITE
            }
        }
    }
    private val renderer by lazy { readOnEdt { StatusCellRenderer() } }

    @Test
    fun `colors only the states that mean something and leaves the others with the default foreground`() {
        val foreground = Color.MAGENTA

        assertThat(PluginStateDto.entries.associateWith { statusColor(it, foreground) }.filterValues { it == foreground }.keys)
            .containsExactlyInAnyOrder(PluginStateDto.DISABLED, PluginStateDto.PREMIUM, PluginStateDto.UNSUPPORTED)
    }

    @Test
    fun `renders a status with a dot, its label and its state color`() {
        val cell = render(LanguageStatusCell.Status(PluginStateDto.DOWNLOADING, label = "Installing..."))

        assertThat(cell.fragments.map { it.text }).containsExactly("Installing...")
        assertThat(cell.component.icon).isNotNull
        assertThat(cell.fragments[0].color).isEqualTo(statusColor(PluginStateDto.DOWNLOADING, Color.BLACK))
    }

    @Test
    fun `renders a disabled status with the table foreground`() {
        val cell = render(LanguageStatusCell.Status(PluginStateDto.DISABLED))

        assertThat(cell.fragments.map { it.text }).containsExactly("Disabled")
        assertThat(cell.fragments[0].color).isEqualTo(Color.BLACK)
    }

    @Test
    fun `renders the pending change next to the status`() {
        val cell = render(LanguageStatusCell.Status(PluginStateDto.ACTIVE, pendingChange = PendingLanguageChange.WILL_DISABLE))

        assertThat(cell.fragments.map { it.text }).containsExactly("Active", " (will be disabled)")
        assertThat(cell.fragments[1].color).isEqualTo(pendingLanguageChangeColor(PendingLanguageChange.WILL_DISABLE))
    }

    @Test
    fun `renders a muted cell without any pending change`() {
        val cell = render(LanguageStatusCell.Muted("Only with Cloud or Server"))

        assertThat(cell.fragments.map { it.text }).containsExactly("Only with Cloud or Server")
    }

    @Test
    fun `uses the selection foreground for a selected row`() {
        val cell = render(LanguageStatusCell.Status(PluginStateDto.FAILED, pendingChange = PendingLanguageChange.WILL_ENABLE), isSelected = true)

        // The colored component paints every fragment of a selected row with the selection foreground
        assertThat(cell.fragments.map { it.color }.toSet()).hasSize(1)
            .doesNotContain(statusColor(PluginStateDto.FAILED, Color.BLACK), pendingLanguageChangeColor(PendingLanguageChange.WILL_ENABLE))
    }

    @Test
    fun `renders retry as a link after the status, underlined when the row is selected`() {
        val value = LanguageStatusCell.Status(PluginStateDto.FAILED, retry = true)

        val unselected = render(value).fragments.single { it.tag != null }
        val selected = render(value, isSelected = true).fragments.single { it.tag != null }

        assertThat(unselected.text).isEqualTo("Retry")
        assertThat(unselected.color).isEqualTo(SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES.fgColor)
        assertThat(selected.underlined).isTrue()
    }

    @Test
    fun `finds retry from the position of the click only`() {
        val value = LanguageStatusCell.Status(PluginStateDto.FAILED, retry = true)
        readOnEdt { table.model = DefaultTableModel(arrayOf<Array<Any?>>(arrayOf(value)), arrayOf<Any?>("Status")) }
        val retryX = (0 until 500).first { render(value).component.getFragmentTagAt(it) != null }

        assertThat(isRetryAt(Point(retryX, 0))).isTrue()
        assertThat(isRetryAt(Point(0, 0))).isFalse()
        assertThat(isRetryAt(Point(retryX + 500, 0))).isFalse()
    }

    @Test
    fun `does not keep the previous row text for an unexpected value`() {
        render(LanguageStatusCell.Status(PluginStateDto.ACTIVE, pendingChange = PendingLanguageChange.WILL_ENABLE, retry = true))

        val cell = render(null)

        assertThat(cell.fragments).isEmpty()
        assertThat(cell.component.icon).isNull()
    }

    private class Fragment(val text: String, val color: Color?, val tag: Any?, val underlined: Boolean)

    private class Rendered(val component: SimpleColoredComponent) {
        val fragments: List<Fragment>
            get() {
                val iterator = component.iterator()
                val fragments = mutableListOf<Fragment>()
                while (iterator.hasNext()) {
                    val text = iterator.next()
                    val attributes = iterator.textAttributes
                    fragments += Fragment(text, attributes.fgColor, iterator.tag, attributes.style and SimpleTextAttributes.STYLE_UNDERLINE != 0)
                }
                return fragments
            }
    }

    private fun isRetryAt(point: Point) = readOnEdt { renderer.isRetryAt(table, 0, 0, point) }

    private fun render(value: Any?, isSelected: Boolean = false): Rendered =
        readOnEdt { Rendered(renderer.getTableCellRendererComponent(table, value, isSelected, false, 0, 0) as SimpleColoredComponent) }
}
