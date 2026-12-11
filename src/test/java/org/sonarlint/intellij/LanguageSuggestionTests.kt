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
package org.sonarlint.intellij

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.UIUtil
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.tuple
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import org.sonarlint.intellij.common.util.SonarLintUtils
import org.sonarlint.intellij.core.LanguageEnablement
import org.sonarlint.intellij.messages.GlobalConfigurationListener
import org.sonarlint.intellij.notifications.LanguageSuggestionCoordinator
import org.sonarsource.sonarlint.core.rpc.protocol.client.language.LanguageEnablementTrigger
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class LanguageSuggestionTests : AbstractSonarLintLightTests() {

    @BeforeEach
    fun prepare() {
        // Important as this starts the notification manager service
        clearNotifications()
        // Light tests share the global settings, and the base class dismisses every language so that unrelated tests stay quiet
        globalSettings.dismissedLanguageSuggestions = emptyList()
    }

    @Test
    fun should_suggest_a_detected_language() {
        suggest(Language.PYTHON)

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "SonarQube for IDE - language detected",
                "We detected the usage of Python. Would you like to enable this language for analysis?"
            )
        )
        val notification = projectNotifications.single()
        assertThat(notification.groupId).isEqualTo("SonarQube for IDE: Language Suggestions")
        assertThat(notification.isImportant).isTrue()
        assertThat(notification.actions.map { it.templatePresentation.text }).containsExactly("Enable", "Manage languages", "Don't ask again")
    }

    @Test
    fun should_close_the_suggestion_when_the_user_enables_the_languages() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()

        performAction(notification, "Enable")

        assertThat(notification.isExpired).isTrue()
        assertThat(LanguageEnablement.current()).contains(Language.PYTHON)
        assertThat(LanguageEnablement.isLanguageSuggestionDismissed(Language.PYTHON)).isTrue()
    }

    @Test
    fun should_close_the_suggestion_when_the_user_asks_not_to_be_asked_again() {
        suggest(Language.JS)
        val notification = projectNotifications.single()
        val enabledBefore = LanguageEnablement.current()

        performAction(notification, "Don't ask again")

        assertThat(notification.isExpired).isTrue()
        assertThat(LanguageEnablement.isLanguageSuggestionDismissed(Language.JS)).isTrue()
        assertThat(LanguageEnablement.current()).isEqualTo(enabledBefore)
    }

    @Test
    fun should_save_the_dismissed_languages_sorted() {
        suggest(Language.RUBY, Language.JS, Language.PYTHON)

        performAction(projectNotifications.single(), "Don't ask again")

        assertThat(globalSettings.dismissedLanguageSuggestions).containsExactly("JS", "PYTHON", "RUBY")
    }

    @Test
    fun should_ask_to_enable_every_detected_language() {
        suggest(Language.PYTHON, Language.JS)

        val first = projectNotifications.single()
        assertThat(first.title).isEqualTo("SonarQube for IDE - languages detected")
        assertThat(first.content).isEqualTo("We detected the usage of JavaScript and Python. Would you like to enable these languages for analysis?")

        suggest(Language.RUBY, Language.JS, Language.PYTHON)

        assertThat(first.isExpired).isTrue()
        assertThat(openNotifications()).extracting("title", "content").containsExactly(
            tuple(
                "SonarQube for IDE - languages detected",
                "We detected the usage of JavaScript, Python and Ruby. Would you like to enable these languages for analysis?"
            )
        )
    }

    @Test
    fun should_keep_the_languages_of_an_unanswered_suggestion_when_the_backend_suggests_another() {
        suggest(Language.JS)
        val first = projectNotifications.single()

        // The backend suggests each language once per session, so the second callback only carries the new language
        suggest(Language.RUBY)

        assertThat(first.isExpired).isTrue()
        val second = openNotifications().single()
        assertThat(second.content).isEqualTo("We detected the usage of JavaScript and Ruby. Would you like to enable these languages for analysis?")

        performAction(second, "Don't ask again")

        assertThat(LanguageEnablement.isLanguageSuggestionDismissed(Language.JS)).isTrue()
        assertThat(LanguageEnablement.isLanguageSuggestionDismissed(Language.RUBY)).isTrue()
    }

    @Test
    fun should_not_suggest_again_the_languages_of_an_answered_suggestion() {
        suggest(Language.JS)
        projectNotifications.single().expire()

        suggest(Language.RUBY)

        assertThat(openNotifications().single().content)
            .isEqualTo("We detected the usage of Ruby. Would you like to enable this language for analysis?")
    }

    @Test
    fun should_not_carry_over_a_suggested_language_enabled_meanwhile() {
        suggest(Language.PYTHON)
        // The user enables Python from the settings, outside the notification
        LanguageEnablement.enable(setOf(Language.PYTHON))

        suggest(Language.JS)

        assertThat(openNotifications().single().content)
            .isEqualTo("We detected the usage of JavaScript. Would you like to enable this language for analysis?")
    }

    @Test
    fun should_not_pop_the_suggestion_up_again_for_a_language_it_already_offers() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()

        // Each module of a multi-module project detects the language again
        suggest(Language.PYTHON)
        suggest(Language.PYTHON)

        assertThat(notification.isExpired).isFalse()
        assertThat(projectNotifications).containsExactly(notification)
    }

    @Test
    fun should_not_pop_the_suggestion_up_again_for_a_dismissed_language() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()
        LanguageEnablement.dismissLanguageSuggestions(setOf(Language.RUBY))

        suggest(Language.RUBY)

        assertThat(notification.isExpired).isFalse()
        assertThat(projectNotifications).containsExactly(notification)
    }

    @Test
    fun should_not_pop_the_suggestion_up_again_for_an_enabled_language() {
        suggest(Language.RUBY)
        val notification = projectNotifications.single()
        LanguageEnablement.enable(setOf(Language.PYTHON))

        suggest(Language.PYTHON)

        assertThat(notification.isExpired).isFalse()
        assertThat(projectNotifications).containsExactly(notification)
    }

    @Test
    fun should_not_suggest_languages_already_enabled_or_dismissed() {
        LanguageEnablement.enable(setOf(Language.PYTHON))
        LanguageEnablement.dismissLanguageSuggestions(setOf(Language.RUBY))

        suggest(Language.PYTHON, Language.RUBY)

        assertThat(projectNotifications).isEmpty()
    }

    @Test
    fun should_close_the_suggestion_when_its_languages_are_dismissed_elsewhere() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()

        LanguageEnablement.dismissLanguageSuggestions(setOf(Language.PYTHON))
        coordinator().refresh()

        assertThat(notification.isExpired).isTrue()
    }

    @Test
    fun should_close_the_suggestion_when_its_languages_are_enabled_in_the_settings() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()

        LanguageEnablement.enable(setOf(Language.PYTHON))
        ApplicationManager.getApplication().messageBus.syncPublisher(GlobalConfigurationListener.TOPIC).applied(globalSettings, globalSettings)

        assertThat(notification.isExpired).isTrue()
    }

    @Test
    fun should_keep_suggesting_the_languages_still_unanswered_when_some_are_answered_elsewhere() {
        suggest(Language.PYTHON, Language.RUBY)
        val first = projectNotifications.single()

        LanguageEnablement.dismissLanguageSuggestions(setOf(Language.PYTHON))
        coordinator().refresh()

        assertThat(first.isExpired).isTrue()
        assertThat(openNotifications().single().content)
            .isEqualTo("We detected the usage of Ruby. Would you like to enable this language for analysis?")
    }

    @Test
    fun should_keep_the_suggestion_when_the_settings_are_applied_without_its_languages() {
        suggest(Language.PYTHON)

        ApplicationManager.getApplication().messageBus.syncPublisher(GlobalConfigurationListener.TOPIC).applied(globalSettings, globalSettings)

        assertThat(openNotifications()).hasSize(1)
    }

    @Test
    fun should_close_the_suggestion_when_the_project_gets_bound() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()

        coordinator().reset()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertThat(notification.isExpired).isTrue()
    }

    @Test
    fun should_open_the_enabled_languages_tab_from_the_suggestion() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()
        var selectedTab: String? = null
        mockSettingsDialog { configurable, selectTab ->
            val component = configurable.createComponent()
            try {
                selectTab.run()
                val tabs = UIUtil.findComponentOfType(component, JBTabbedPane::class.java)
                selectedTab = tabs?.getTitleAt(tabs.selectedIndex)
            } finally {
                configurable.disposeUIResources()
            }
            false
        }

        performAction(notification, "Manage languages")

        assertThat(selectedTab).isEqualTo("Enabled Languages")
        assertThat(LanguageEnablement.isLanguageSuggestionDismissed(Language.PYTHON)).isFalse()
    }

    @Test
    fun should_close_the_suggestion_when_the_settings_are_closed_with_ok() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()
        mockSettingsDialog { _, _ -> true }

        performAction(notification, "Manage languages")

        assertThat(notification.isExpired).isTrue()
    }

    @Test
    fun should_keep_the_suggestion_when_the_settings_are_cancelled() {
        suggest(Language.PYTHON)
        val notification = projectNotifications.single()
        mockSettingsDialog { _, _ -> false }

        performAction(notification, "Manage languages")

        assertThat(notification.isExpired).isFalse()
    }

    private fun suggest(vararg languages: Language) {
        SonarLintIntelliJClient.suggestEnablingLanguages(projectBackendId, languages.toSet(), LanguageEnablementTrigger.FILE_OPENED)
        // The callback comes from a backend thread and is handled on the EDT
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    private fun openNotifications() = projectNotifications.filter { !it.isExpired }

    private fun coordinator() = SonarLintUtils.getService(project, LanguageSuggestionCoordinator::class.java)

    private fun mockSettingsDialog(onEdit: (Configurable, Runnable) -> Boolean) {
        val showSettings = mock(ShowSettingsUtil::class.java)
        replaceApplicationService(ShowSettingsUtil::class.java, showSettings)
        whenever(showSettings.editConfigurable(eq(project), any<Configurable>(), any<Runnable>())).thenAnswer { invocation ->
            onEdit(invocation.getArgument<Configurable>(1), invocation.getArgument<Runnable>(2))
        }
    }

    private fun performAction(notification: Notification, actionText: String) {
        val action = notification.actions.single { it.templatePresentation.text == actionText } as NotificationAction
        action.actionPerformed(SonarLintTestUtils.createAnActionEvent(project), notification)
    }
}
