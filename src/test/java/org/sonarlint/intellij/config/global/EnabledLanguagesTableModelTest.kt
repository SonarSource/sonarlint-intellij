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
import org.sonarlint.intellij.config.languages.LanguageStatusCell
import org.sonarlint.intellij.config.languages.PendingLanguageChange
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.ArtifactSourceDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class EnabledLanguagesTableModelTest {

    @Test
    fun `a language enabled by default can be turned off without moving`() {
        val secrets = status(Language.SECRETS, PluginStateDto.ACTIVE, "Secrets")
        val python = status(Language.PYTHON, PluginStateDto.DISABLED, "Python")
        val model = EnabledLanguagesTableModel(EnumSet.allOf(Language::class.java), NONE, EnumSet.of(Language.SECRETS))
        model.setStatuses(listOf(python, secrets))

        assertThat(names(model)).containsExactly("Secrets", "Python")
        assertThat(model.isCellEditable(0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isTrue()
        assertThat(model.getColumnName(EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isEqualTo("Enabled")
        assertThat(model.getValueAt(0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isEqualTo(true)
        assertThat(status(model, 1)).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DISABLED))

        model.setValueAt(false, 0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)
        model.setValueAt(true, 1, EnabledLanguagesTableModel.Column.ENABLED.ordinal)

        assertThat(names(model)).containsExactly("Secrets", "Python")
        assertThat(model.getValueAt(0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isEqualTo(false)
        assertThat(status(model, 0)).isEqualTo(LanguageStatusCell.Status(PluginStateDto.ACTIVE, pendingChange = PendingLanguageChange.WILL_DISABLE))
        assertThat(status(model, 1)).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DISABLED, pendingChange = PendingLanguageChange.WILL_ENABLE))
        assertThat(model.selectedLanguages()).containsExactly(Language.PYTHON)
    }

    @Test
    fun `saved languages come first and keep their place when statuses change`() {
        val statuses = listOf(
            status(Language.PYTHON, PluginStateDto.ACTIVE, "Python"),
            status(Language.TEXT, PluginStateDto.ACTIVE, "Text"),
            status(Language.SECRETS, PluginStateDto.ACTIVE, "Secrets"),
            status(Language.C, PluginStateDto.ACTIVE, "C"),
            status(Language.CPP, PluginStateDto.ACTIVE, "C++"),
        )
        val model = EnabledLanguagesTableModel(EnumSet.allOf(Language::class.java), NONE, EnumSet.of(Language.TEXT, Language.SECRETS))
        model.setStatuses(statuses)
        model.setValueAt(true, row(model, "Python"), EnabledLanguagesTableModel.Column.ENABLED.ordinal)

        model.setStatuses(statuses)

        assertThat(names(model)).containsExactly("Secrets", "Text", "C", "C++", "Python")
        assertThat(model.selectedLanguages()).containsExactlyInAnyOrder(Language.PYTHON, Language.TEXT, Language.SECRETS)
    }

    @Test
    fun `languages available only in connected mode stay at the bottom`() {
        val model = EnabledLanguagesTableModel(EnumSet.of(Language.C, Language.PYTHON, Language.TEXT), EnumSet.of(Language.SHELL, Language.AZUREPIPELINES), EnumSet.of(Language.TEXT))
        model.setStatuses(
            listOf(
                status(Language.SHELL, PluginStateDto.DISABLED, "Shell"),
                status(Language.PYTHON, PluginStateDto.DISABLED, "Python"),
                status(Language.AZUREPIPELINES, PluginStateDto.PREMIUM, "Azure Pipelines"),
                status(Language.TEXT, PluginStateDto.ACTIVE, "Text"),
                status(Language.C, PluginStateDto.DISABLED, "C"),
            )
        )

        assertThat(names(model)).containsExactly("Text", "C", "Python", "Azure Pipelines", "Shell")
    }

    @Test
    fun `connected-only rows are muted and cannot be toggled`() {
        val model = EnabledLanguagesTableModel(EnumSet.of(Language.PYTHON), EnumSet.of(Language.SHELL), NONE)
        model.setStatuses(listOf(status(Language.PYTHON, PluginStateDto.DISABLED, "Python"), status(Language.SHELL, PluginStateDto.DISABLED, "Shell")))

        assertThat(model.getValueAt(1, EnabledLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal)).isEqualTo(LanguageStatusCell.Muted("Shell"))
        assertThat(status(model, 1)).isEqualTo(LanguageStatusCell.Muted(EnabledLanguagesTableModel.CONNECTED_ONLY_STATUS))
        assertThat(model.isCellEditable(1, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isFalse()
        assertThat(model.getValueAt(1, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isEqualTo(false)

        model.setValueAt(true, 1, EnabledLanguagesTableModel.Column.ENABLED.ordinal)

        assertThat(model.getValueAt(1, EnabledLanguagesTableModel.Column.ENABLED.ordinal)).isEqualTo(false)
        assertThat(model.selectedLanguages()).isEmpty()
    }

    @Test
    fun `a saved connected-only language is never selected`() {
        val model = EnabledLanguagesTableModel(EnumSet.of(Language.PYTHON), EnumSet.of(Language.SHELL), EnumSet.of(Language.PYTHON, Language.SHELL))

        assertThat(model.selectedLanguages()).containsExactly(Language.PYTHON)
    }

    @Test
    fun `a language being downloaded shows as installing`() {
        val model = EnabledLanguagesTableModel(EnumSet.of(Language.PYTHON), NONE, EnumSet.of(Language.PYTHON))
        model.setStatuses(listOf(status(Language.PYTHON, PluginStateDto.DOWNLOADING, "Python")))

        assertThat(status(model, 0)).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DOWNLOADING, label = "Installing..."))
    }

    @Test
    fun `an active language that is not saved shows as disabled until it is saved`() {
        val model = EnabledLanguagesTableModel(EnumSet.of(Language.PYTHON), NONE, NONE)
        model.setStatuses(listOf(status(Language.PYTHON, PluginStateDto.ACTIVE, "Python")))

        assertThat(status(model, 0)).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DISABLED))
    }

    @Test
    fun `rows without a language, unsupported ones and standalone premium ones are not listed`() {
        val model = EnabledLanguagesTableModel(EnumSet.of(Language.PYTHON, Language.JAVA, Language.TEXT), EnumSet.of(Language.SHELL, Language.GO), NONE)

        model.setStatuses(
            listOf(
                PluginStatusDto(null, "Unknown", PluginStateDto.ACTIVE, ArtifactSourceDto.EMBEDDED, null, null, null),
                status(Language.PYTHON, PluginStateDto.UNSUPPORTED, "Python"),
                status(Language.JAVA, PluginStateDto.PREMIUM, "Java"),
                status(Language.TEXT, PluginStateDto.DISABLED, "Text"),
                status(Language.SHELL, PluginStateDto.PREMIUM, "Shell"),
                status(Language.GO, PluginStateDto.UNSUPPORTED, "Go"),
            )
        )

        assertThat(names(model)).containsExactly("Text", "Shell")
    }

    @Test
    fun `reset replaces the saved selection and the user's edits in place`() {
        val model = EnabledLanguagesTableModel(EnumSet.allOf(Language::class.java), NONE, EnumSet.of(Language.SECRETS))
        model.setStatuses(listOf(status(Language.SECRETS, PluginStateDto.ACTIVE, "Secrets"), status(Language.PYTHON, PluginStateDto.DISABLED, "Python")))
        model.setValueAt(true, row(model, "Python"), EnabledLanguagesTableModel.Column.ENABLED.ordinal)
        var notified = 0
        model.addTableModelListener { notified++ }

        model.reset(EnumSet.of(Language.PYTHON))

        assertThat(notified).isEqualTo(1)
        assertThat(names(model)).containsExactly("Python", "Secrets")
        assertThat(model.selectedLanguages()).containsExactly(Language.PYTHON)
        assertThat(status(model, 0)).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DISABLED))
    }

    @Test
    fun `a language outside both catalogs is not listed whatever its state`() {
        val model = EnabledLanguagesTableModel(EnumSet.of(Language.PYTHON), EnumSet.of(Language.SHELL), NONE)

        model.setStatuses(
            listOf(
                status(Language.PYTHON, PluginStateDto.DISABLED, "Python"),
                status(Language.GO, PluginStateDto.DISABLED, "Go"),
                status(Language.C, PluginStateDto.ACTIVE, "C"),
                status(Language.CPP, PluginStateDto.PREMIUM, "C++"),
                status(Language.SHELL, PluginStateDto.PREMIUM, "Shell"),
            )
        )

        assertThat(names(model)).containsExactly("Python", "Shell")
        assertThat(model.listedStatuses().map { it.pluginName }).containsExactly("Python", "Shell")
    }

    @Test
    fun `an unsaved language stays disabled with a pending change until it is unchecked`() {
        val model = EnabledLanguagesTableModel(EnumSet.of(Language.PYTHON), NONE, NONE)
        model.setStatuses(listOf(status(Language.PYTHON, PluginStateDto.DISABLED, "Python")))
        model.setValueAt(true, 0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)

        model.setStatuses(listOf(status(Language.PYTHON, PluginStateDto.ACTIVE, "Python")))

        assertThat(status(model, 0)).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DISABLED, pendingChange = PendingLanguageChange.WILL_ENABLE))

        model.setValueAt(false, 0, EnabledLanguagesTableModel.Column.ENABLED.ordinal)

        assertThat(status(model, 0)).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DISABLED))
    }

    @Test
    fun `only a saved failed on-demand analyzer offers retry`() {
        val model = EnabledLanguagesTableModel(
            EnumSet.allOf(Language::class.java),
            NONE,
            EnumSet.of(Language.CPP, Language.SECRETS),
        )
        model.setStatuses(
            listOf(
                failed(Language.CPP, "C++", ArtifactSourceDto.ON_DEMAND),
                failed(Language.SECRETS, "Secrets", ArtifactSourceDto.EMBEDDED),
                failed(Language.PYTHON, "Python", ArtifactSourceDto.ON_DEMAND),
            ),
        )

        assertThat(status(model, row(model, "C++"))).isEqualTo(LanguageStatusCell.Status(PluginStateDto.FAILED, retry = true))
        assertThat(status(model, row(model, "Secrets"))).isEqualTo(LanguageStatusCell.Status(PluginStateDto.FAILED))
        assertThat(status(model, row(model, "Python"))).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DISABLED))
        assertThat(model.retryableLanguageAt(row(model, "C++"))).isEqualTo(Language.CPP)
        assertThat(model.retryableLanguageAt(row(model, "Secrets"))).isNull()
        assertThat(model.retryableLanguageAt(row(model, "Python"))).isNull()
    }

    @Test
    fun `a failed on-demand analyzer the user is turning off does not offer retry`() {
        val model = EnabledLanguagesTableModel(EnumSet.allOf(Language::class.java), NONE, EnumSet.of(Language.CPP))
        model.setStatuses(listOf(failed(Language.CPP, "C++", ArtifactSourceDto.ON_DEMAND)))

        model.setValueAt(false, row(model, "C++"), EnabledLanguagesTableModel.Column.ENABLED.ordinal)

        assertThat(status(model, row(model, "C++")))
            .isEqualTo(LanguageStatusCell.Status(PluginStateDto.FAILED, pendingChange = PendingLanguageChange.WILL_DISABLE))
        assertThat(model.retryableLanguageAt(row(model, "C++"))).isNull()
    }

    @Test
    fun `a failed analyzer only available with a connection does not offer retry`() {
        val model = EnabledLanguagesTableModel(NONE, EnumSet.of(Language.CPP), NONE)
        model.setStatuses(listOf(failed(Language.CPP, "C++", ArtifactSourceDto.ON_DEMAND)))

        assertThat(model.retryableLanguageAt(row(model, "C++"))).isNull()
    }

    @Test
    fun `a requested retry hides Retry until the status moves on`() {
        val model = EnabledLanguagesTableModel(EnumSet.allOf(Language::class.java), NONE, EnumSet.of(Language.CPP))
        model.setStatuses(listOf(PluginStatusDto(Language.CPP, "C++", PluginStateDto.DOWNLOADING, ArtifactSourceDto.ON_DEMAND, null, null, null)))

        assertThat(status(model, row(model, "C++"))).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DOWNLOADING, "Installing..."))
    }

    @Test
    fun `Retry is offered again when the retry request could not be sent`() {
        val model = EnabledLanguagesTableModel(EnumSet.allOf(Language::class.java), NONE, EnumSet.of(Language.CPP))
        model.setStatuses(listOf(failed(Language.CPP, "C++", ArtifactSourceDto.ON_DEMAND)))
        model.markRetryRequested(row(model, "C++"))

        model.unmarkRetryRequested(Language.CPP)

        assertThat(model.retryableLanguageAt(row(model, "C++"))).isEqualTo(Language.CPP)
    }

    @Test
    fun `a snapshot where the language still reads as failed keeps Retry hidden`() {
        val model = EnabledLanguagesTableModel(EnumSet.allOf(Language::class.java), NONE, EnumSet.of(Language.CPP))
        model.setStatuses(listOf(failed(Language.CPP, "C++", ArtifactSourceDto.ON_DEMAND)))
        model.markRetryRequested(row(model, "C++"))

        model.setStatuses(
            listOf(failed(Language.CPP, "C++", ArtifactSourceDto.ON_DEMAND), failed(Language.SECRETS, "Secrets", ArtifactSourceDto.ON_DEMAND)),
        )

        assertThat(model.retryableLanguageAt(row(model, "C++"))).isNull()
    }

    @Test
    fun `Retry is offered again when the status moves on and fails again`() {
        val model = EnabledLanguagesTableModel(EnumSet.allOf(Language::class.java), NONE, EnumSet.of(Language.CPP))
        model.setStatuses(listOf(failed(Language.CPP, "C++", ArtifactSourceDto.ON_DEMAND)))
        model.markRetryRequested(row(model, "C++"))

        model.setStatuses(listOf(PluginStatusDto(Language.CPP, "C++", PluginStateDto.DOWNLOADING, ArtifactSourceDto.ON_DEMAND, null, null, null)))
        assertThat(status(model, row(model, "C++"))).isEqualTo(LanguageStatusCell.Status(PluginStateDto.DOWNLOADING, "Installing..."))
        model.setStatuses(listOf(failed(Language.CPP, "C++", ArtifactSourceDto.ON_DEMAND)))

        assertThat(model.retryableLanguageAt(row(model, "C++"))).isEqualTo(Language.CPP)
    }

    private fun failed(language: Language, name: String, source: ArtifactSourceDto) =
        PluginStatusDto(language, name, PluginStateDto.FAILED, source, null, null, null)

    private fun status(model: EnabledLanguagesTableModel, row: Int) =
        model.getValueAt(row, EnabledLanguagesTableModel.Column.STATUS.ordinal)

    private fun row(model: EnabledLanguagesTableModel, name: String) =
        names(model).indexOf(name)

    private fun names(model: EnabledLanguagesTableModel) = (0 until model.rowCount).map {
        when (val value = model.getValueAt(it, EnabledLanguagesTableModel.Column.ANALYSIS_TYPE.ordinal)) {
            is PluginStatusDto -> value.pluginName
            is LanguageStatusCell.Muted -> value.label
            else -> error("Unexpected cell $value")
        }
    }

    private fun status(language: Language, state: PluginStateDto, name: String = language.name) =
        PluginStatusDto(language, name, state, ArtifactSourceDto.EMBEDDED, null, null, null)

    private companion object {
        val NONE: Set<Language> = EnumSet.noneOf(Language::class.java)
    }
}
