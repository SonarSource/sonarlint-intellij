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
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.config.project.supported.languages.LanguageStatusCell
import org.sonarlint.intellij.config.project.supported.languages.PendingLanguageChange
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.ArtifactSourceDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class EnabledLanguagesTableModelTest {

    @Test
    fun `a language enabled by default can be turned off without moving`() {
        val secrets = status(Language.SECRETS, PluginStateDto.ACTIVE, "Secrets")
        val python = status(Language.PYTHON, PluginStateDto.DISABLED, "Python")
        val model = EnabledLanguagesTableModel(
            listOf(python, secrets),
            EnumSet.of(Language.SECRETS),
            EnumSet.of(Language.SECRETS),
        )

        assertThat(names(model)).containsExactly("Secrets", "Python")
        assertThat(model.isCellEditable(0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isTrue()
        assertThat(model.getColumnName(EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isEqualTo("Enabled")
        assertThat(model.getValueAt(0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isEqualTo(true)
        assertThat(status(model, 1)).isEqualTo(LanguageStatusCell(PluginStateDto.DISABLED))

        model.setValueAt(false, 0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)
        model.setValueAt(true, 1, EnabledLanguagesTableModel.Column.ENABLED.ordinal)

        assertThat(names(model)).containsExactly("Secrets", "Python")
        assertThat(model.getValueAt(0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isEqualTo(false)
        assertThat(status(model, 0)).isEqualTo(LanguageStatusCell(PluginStateDto.ACTIVE, PendingLanguageChange.WILL_DISABLE))
        assertThat(status(model, 1)).isEqualTo(LanguageStatusCell(PluginStateDto.DISABLED, PendingLanguageChange.WILL_ENABLE))
        assertThat(model.selectedLanguages()).containsExactly(Language.PYTHON)
    }

    @Test
    fun `selected languages come first in the order captured when the model is built`() {
        val model = EnabledLanguagesTableModel(
            listOf(
                status(Language.PYTHON, PluginStateDto.ACTIVE, "Python"),
                status(Language.TEXT, PluginStateDto.ACTIVE, "Text"),
                status(Language.SECRETS, PluginStateDto.ACTIVE, "Secrets"),
                status(Language.C, PluginStateDto.ACTIVE, "C"),
                status(Language.CPP, PluginStateDto.ACTIVE, "C++"),
            ),
            EnumSet.of(Language.PYTHON, Language.TEXT, Language.SECRETS),
            EnumSet.of(Language.TEXT, Language.SECRETS),
        )

        assertThat(names(model)).containsExactly("Secrets", "Text", "C", "C++", "Python")
    }

    @Test
    fun `languages available only in connected mode stay at the bottom`() {
        val model = EnabledLanguagesTableModel(
            listOf(
                status(Language.SHELL, PluginStateDto.DISABLED, "Shell"),
                status(Language.PYTHON, PluginStateDto.DISABLED, "Python"),
                status(Language.AZUREPIPELINES, PluginStateDto.PREMIUM, "Azure Pipelines"),
                status(Language.TEXT, PluginStateDto.ACTIVE, "Text"),
                status(Language.C, PluginStateDto.DISABLED, "C"),
            ),
            EnumSet.of(Language.TEXT),
            EnumSet.of(Language.TEXT),
            EnumSet.of(Language.C, Language.PYTHON, Language.TEXT),
        )

        assertThat(names(model)).containsExactly("Text", "C", "Python", "Azure Pipelines", "Shell")
    }

    @Test
    fun `only a saved failed on-demand analyzer offers retry`() {
        val model = EnabledLanguagesTableModel(
            listOf(
                PluginStatusDto(Language.CPP, "C++", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND, null, null, null),
                PluginStatusDto(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.EMBEDDED, null, null, null),
                PluginStatusDto(Language.PYTHON, "Python", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND, null, null, null),
            ),
            EnumSet.of(Language.CPP, Language.SECRETS),
            EnumSet.of(Language.CPP, Language.SECRETS),
        )

        assertThat(status(model, row(model, "C++"))).isEqualTo(LanguageStatusCell(PluginStateDto.FAILED, null, null, true))
        assertThat(status(model, row(model, "Secrets"))).isEqualTo(LanguageStatusCell(PluginStateDto.FAILED))
        assertThat(status(model, row(model, "Python"))).isEqualTo(LanguageStatusCell(PluginStateDto.DISABLED))
    }

    private fun status(model: EnabledLanguagesTableModel, row: Int) =
        model.getValueAt(row, EnabledLanguagesTableModel.Column.STATUS.ordinal)

    private fun row(model: EnabledLanguagesTableModel, name: String) =
        names(model).indexOf(name)

    private fun names(model: EnabledLanguagesTableModel) = (0 until model.rowCount).map {
        (model.getValueAt(it, EnabledLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal) as PluginStatusDto).pluginName
    }

    private fun status(language: Language, state: PluginStateDto, name: String = language.name) =
        PluginStatusDto(language, name, state, ArtifactSourceDto.EMBEDDED, null, null, null)
}
