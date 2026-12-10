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

import com.intellij.ide.BrowserUtil
import com.intellij.ui.HyperlinkLabel
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.Color
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JPanel
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.documentation.SonarLintDocumentation
import org.sonarlint.intellij.telemetry.SonarLintTelemetry
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto

private val BACKGROUND_COLOR = JBColor(Color(242, 243, 245), Color(49, 52, 56))
private val BORDER_COLOR = JBColor(Color(210, 212, 216), Color(69, 73, 78))

/**
 * Banner inviting to set up connected mode. Hovering "extended language support" lists the languages only available
 * in connected mode, see [showExtendedLanguages].
 */
class ConnectedModeBanner(
    onSetupConnectedMode: () -> Unit,
) : JPanel(GridBagLayout()) {

    private val extendedLangLabel = JBLabel("<html><u>extended language support</u></html>").apply {
        foreground = UIUtil.getLabelForeground()
    }

    init {
        background = BACKGROUND_COLOR
        border = BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER_COLOR), JBUI.Borders.empty(10, 14))
        val gbc = GridBagConstraints().apply {
            gridx = 0
            anchor = GridBagConstraints.WEST
            fill = GridBagConstraints.HORIZONTAL
            weightx = 1.0
        }

        val titleLabel = JBLabel("Get more from your analysis").apply {
            foreground = UIUtil.getLabelForeground()
            font = font.deriveFont(Font.BOLD)
        }
        gbc.gridy = 0
        gbc.insets = JBUI.insetsBottom(4)
        add(titleLabel, gbc)

        val descRow = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply { isOpaque = false }
        descRow.add(JBLabel("Connect to ").apply { foreground = UIUtil.getLabelForeground() })
        descRow.add(HyperlinkLabel("SonarQube Server or Cloud").apply {
            addHyperlinkListener { BrowserUtil.browse(SonarLintDocumentation.Intellij.CONNECTED_MODE_LINK) }
        })
        descRow.add(JBLabel(" to unlock ").apply { foreground = UIUtil.getLabelForeground() })
        descRow.add(extendedLangLabel)
        descRow.add(JBLabel(" and advanced security rules for your existing code.").apply {
            foreground = UIUtil.getLabelForeground()
        })
        gbc.gridy = 1
        gbc.insets = JBUI.insetsBottom(8)
        add(descRow, gbc)

        val setupButton = JButton("Set up connection").apply {
            addActionListener {
                getService(SonarLintTelemetry::class.java).supportedLanguagesPanelCtaClicked()
                onSetupConnectedMode()
            }
        }
        gbc.gridy = 2
        gbc.fill = GridBagConstraints.NONE
        gbc.insets = JBUI.emptyInsets()
        add(setupButton, gbc)
    }

    /** Keeps the previous list when [statuses] contain no premium language. */
    fun showExtendedLanguages(statuses: List<PluginStatusDto>) {
        val premiumLanguages = statuses.filter { it.state == PluginStateDto.PREMIUM }.mapNotNull { it.pluginName }.sorted()
        if (premiumLanguages.isNotEmpty()) {
            extendedLangLabel.toolTipText = premiumLanguages.joinToString(", ")
        }
    }
}
