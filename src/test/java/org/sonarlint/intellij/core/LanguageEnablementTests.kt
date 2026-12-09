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
package org.sonarlint.intellij.core

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintLightTests
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class LanguageEnablementTests : AbstractSonarLintLightTests() {

    private var savedNames: List<String>? = null

    @BeforeEach
    fun saveSelection() {
        savedNames = globalSettings.enabledLanguageNames
    }

    @AfterEach
    fun restoreSelection() {
        globalSettings.enabledLanguageNames = savedNames
        getService(BackendService::class.java).setEnabledLanguages(LanguageEnablement.current())
    }

    @Test
    fun should_start_from_the_default_languages_when_nothing_is_saved() {
        globalSettings.enabledLanguageNames = null

        assertThat(LanguageEnablement.current()).isEqualTo(EnabledLanguages.defaultEnabledLanguages())
    }

    @Test
    fun should_keep_an_empty_selection_instead_of_the_defaults() {
        globalSettings.enabledLanguageNames = emptyList()

        assertThat(LanguageEnablement.current()).isEmpty()
    }

    @Test
    fun should_save_a_language_turned_on() {
        globalSettings.enabledLanguageNames = listOf("SECRETS")

        LanguageEnablement.setEnabled(setOf(Language.PYTHON), true)

        assertThat(globalSettings.enabledLanguageNames).containsExactly("PYTHON", "SECRETS")
        assertThat(LanguageEnablement.current()).containsExactlyInAnyOrder(Language.SECRETS, Language.PYTHON)
    }

    @Test
    fun should_save_a_language_turned_off() {
        globalSettings.enabledLanguageNames = listOf("PYTHON", "SECRETS")

        LanguageEnablement.setEnabled(setOf(Language.PYTHON), false)

        assertThat(globalSettings.enabledLanguageNames).containsExactly("SECRETS")
    }

    @Test
    fun should_save_the_defaults_explicitly_once_the_user_changes_the_selection() {
        globalSettings.enabledLanguageNames = null
        val defaults = EnabledLanguages.defaultEnabledLanguages()

        LanguageEnablement.setEnabled(setOf(Language.PYTHON), true)
        LanguageEnablement.setEnabled(setOf(Language.PYTHON), false)

        assertThat(globalSettings.enabledLanguageNames).isNotNull
        assertThat(LanguageEnablement.current()).isEqualTo(defaults)
    }

    @Test
    fun should_keep_following_the_defaults_when_the_selection_does_not_change() {
        globalSettings.enabledLanguageNames = null

        val changed = LanguageEnablement.select(globalSettings, EnabledLanguages.defaultEnabledLanguages())

        assertThat(changed).isFalse()
        assertThat(globalSettings.enabledLanguageNames).isNull()
    }

    @Test
    fun should_ignore_a_saved_language_that_standalone_mode_does_not_support() {
        globalSettings.enabledLanguageNames = listOf("COBOL", "SECRETS")

        assertThat(LanguageEnablement.current()).containsExactly(Language.SECRETS)
    }

    @Test
    fun should_ignore_a_saved_language_that_no_longer_exists() {
        globalSettings.enabledLanguageNames = listOf("REMOVED_LANGUAGE", "SECRETS")

        assertThat(LanguageEnablement.current()).containsExactly(Language.SECRETS)
    }

    @Test
    fun should_not_save_a_language_that_standalone_mode_does_not_support() {
        globalSettings.enabledLanguageNames = listOf("SECRETS")

        LanguageEnablement.setEnabled(setOf(Language.COBOL), true)

        assertThat(globalSettings.enabledLanguageNames).containsExactly("SECRETS")
    }
}
