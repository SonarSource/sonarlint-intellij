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

    private var wasCustomized = false
    private var savedLanguages = emptySet<Language>()

    @BeforeEach
    fun saveSelection() {
        wasCustomized = globalSettings.isEnabledLanguagesCustomized
        savedLanguages = globalSettings.enabledLanguages
    }

    @AfterEach
    fun restoreSelection() {
        globalSettings.enabledLanguages = savedLanguages
        globalSettings.isEnabledLanguagesCustomized = wasCustomized
        getService(BackendService::class.java).setEnabledLanguages(globalSettings.enabledLanguagesForBackend)
    }

    @Test
    fun should_start_from_the_default_languages_when_nothing_is_saved() {
        globalSettings.isEnabledLanguagesCustomized = false

        assertThat(LanguageEnablement.current()).isEqualTo(EnabledLanguages.defaultEnabledLanguages())
    }

    @Test
    fun should_save_a_language_turned_on() {
        globalSettings.enabledLanguages = setOf(Language.SECRETS)

        LanguageEnablement.setEnabled(Language.PYTHON, true)

        assertThat(globalSettings.isEnabledLanguagesCustomized).isTrue()
        assertThat(globalSettings.enabledLanguages).containsExactlyInAnyOrder(Language.SECRETS, Language.PYTHON)
        assertThat(LanguageEnablement.current()).containsExactlyInAnyOrder(Language.SECRETS, Language.PYTHON)
    }

    @Test
    fun should_save_a_language_turned_off() {
        globalSettings.enabledLanguages = setOf(Language.SECRETS, Language.PYTHON)

        LanguageEnablement.setEnabled(Language.PYTHON, false)

        assertThat(globalSettings.enabledLanguages).containsExactly(Language.SECRETS)
    }

    @Test
    fun should_ignore_a_saved_language_that_standalone_mode_does_not_support() {
        globalSettings.enabledLanguages = setOf(Language.SECRETS, Language.COBOL)

        assertThat(LanguageEnablement.current()).containsExactly(Language.SECRETS)
    }

    @Test
    fun should_not_save_a_language_that_standalone_mode_does_not_support() {
        globalSettings.enabledLanguages = setOf(Language.SECRETS)

        LanguageEnablement.setEnabled(Language.COBOL, true)

        assertThat(globalSettings.enabledLanguages).containsExactly(Language.SECRETS)
    }
}
