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

import com.intellij.openapi.application.ApplicationManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintLightTests
import java.util.concurrent.TimeUnit
import org.awaitility.Awaitility
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.global.SonarLintGlobalSettings
import org.sonarlint.intellij.messages.GlobalConfigurationListener
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class LanguageEnablementTests : AbstractSonarLintLightTests() {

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

        LanguageEnablement.enable(setOf(Language.PYTHON))

        assertThat(globalSettings.enabledLanguageNames).containsExactly("PYTHON", "SECRETS")
        assertThat(LanguageEnablement.current()).containsExactlyInAnyOrder(Language.SECRETS, Language.PYTHON)
    }

    @Test
    fun should_save_the_defaults_explicitly_once_the_user_enables_a_language() {
        globalSettings.enabledLanguageNames = null
        val defaults = EnabledLanguages.defaultEnabledLanguages()

        LanguageEnablement.enable(setOf(Language.PYTHON))

        assertThat(globalSettings.enabledLanguageNames).isNotNull
        assertThat(LanguageEnablement.current()).isEqualTo(defaults + Language.PYTHON)
    }

    @Test
    fun should_keep_following_the_defaults_when_the_languages_to_enable_are_already_enabled() {
        globalSettings.enabledLanguageNames = null

        LanguageEnablement.enable(EnabledLanguages.defaultEnabledLanguages())

        assertThat(globalSettings.enabledLanguageNames).isNull()
    }

    @Test
    fun should_keep_following_the_defaults_when_the_selection_does_not_change() {
        globalSettings.enabledLanguageNames = null

        LanguageEnablement.select(globalSettings, EnabledLanguages.defaultEnabledLanguages())

        assertThat(globalSettings.enabledLanguageNames).isNull()
    }

    @Test
    fun should_save_the_selection_explicitly_when_it_changes() {
        globalSettings.enabledLanguageNames = null

        LanguageEnablement.select(globalSettings, setOf(Language.PYTHON))

        assertThat(globalSettings.enabledLanguageNames).containsExactly("PYTHON")
    }

    @Test
    fun should_tell_the_backend_when_the_applied_settings_change_the_selection() {
        val previous = SonarLintGlobalSettings()
        val applied = SonarLintGlobalSettings()
        applied.enabledLanguageNames = listOf("XML")
        // What the settings dialog does when applying, it also lets the test reset the selection afterwards
        globalSettings.enabledLanguageNames = applied.enabledLanguageNames

        ApplicationManager.getApplication().messageBus.syncPublisher(GlobalConfigurationListener.TOPIC).applied(previous, applied)

        Awaitility.await().atMost(60, TimeUnit.SECONDS).untilAsserted {
            val statuses = getService(BackendService::class.java).getStandalonePluginStatuses().get(20, TimeUnit.SECONDS)
            assertThat(statuses.pluginStatuses.single { it.language == Language.XML }.state).isIn(PluginStateDto.ACTIVE, PluginStateDto.SYNCED)
        }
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

        LanguageEnablement.enable(setOf(Language.COBOL))

        assertThat(globalSettings.enabledLanguageNames).containsExactly("SECRETS")
    }
}
