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
package org.sonarlint.intellij.ui.settings

import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.UIUtil
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintUILightTests
import org.sonarlint.intellij.SonarLintIntelliJClient
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.global.EnabledLanguagesPanel
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.core.EnabledLanguages
import org.sonarsource.sonarlint.core.commons.api.SonarLanguage
import org.sonarlint.intellij.config.languages.PendingLanguageChange
import org.sonarlint.intellij.config.languages.pendingLanguageChangeColor
import org.sonarlint.intellij.config.languages.statusColor
import org.sonarlint.intellij.fixtures.readOnEdt
import org.sonarlint.intellij.ui.page.settings.global.EnabledLanguagesTabPage
import org.sonarlint.intellij.ui.page.settings.global.SonarLintGlobalSettingsPage
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.ArtifactSourceDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language
import java.awt.Component
import java.awt.Container
import java.awt.Cursor
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class EnabledLanguagesLightTests : AbstractSonarLintUILightTests() {

    @Test
    fun should_name_the_tab_and_the_checkbox_column() {
        val settings = openSqIdeSettings()

        assertThat(settings.tabTitles).contains("Enabled Languages")
        assertThat(settings.enabledLanguagesTab.disclaimer)
            .isEqualTo("These settings apply only in standalone mode, when not connected to SonarQube Server or Cloud.")
        assertThat(settings.enabledLanguagesTab.columnNames)
            .containsExactly("Enabled", "Analysis Type", "Status")
    }

    @Test
    fun should_list_enabled_languages_first_and_sort_each_group() {
        val languages = openLanguages()

        val enabled = languages.rows.filter { it.enabled }
        val optional = languages.rows.filter { !it.enabled && it.status != "Only with Cloud or Server" }
        val connectedOnly = languages.rows.filter { it.status == "Only with Cloud or Server" }

        // The light tests run in IntelliJ IDEA, where the defaults are Secrets, Text, Java and Kotlin.
        assertThat(enabled.map { it.name }).containsExactly("Java", "Kotlin", "Secrets", "Text")
        assertThat(optional.map { it.name }).isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER).isNotEmpty()
        assertThat(connectedOnly.map { it.name }).isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER).isNotEmpty()
        assertThat(languages.rows.map { it.name }).containsExactlyElementsOf(
            enabled.map { it.name } + optional.map { it.name } + connectedOnly.map { it.name },
        )
        assertThat(languages.rows.filter { it.status != "Only with Cloud or Server" }).allSatisfy { assertThat(it.canToggle).isTrue() }
        assertThat(languages.rows.filter { it.status == "Only with Cloud or Server" }).isNotEmpty.allSatisfy {
            assertThat(it.canToggle).isFalse()
            assertThat(it.nameAppearsDisabled).isTrue()
            assertThat(it.checkboxAppearsDisabled).isTrue()
        }
    }

    @Test
    fun should_turn_off_a_default_language_without_reordering_until_the_view_is_rebuilt() {
        val settings = openLoadedSettings()
        val languages = settings.enabledLanguagesTab
        val orderBefore = languages.rows.map { it.name }
        val secretsStatus = languages.row("Secrets").status

        languages.setEnabled("Secrets", false)
        languages.setEnabled("Python", true)

        val secrets = languages.row("Secrets")
        assertThat(secrets.enabled).isFalse()
        assertThat(secrets.status).isEqualTo(secretsStatus)
        assertThat(secrets.pendingStatus).isEqualTo(PendingLanguageChange.WILL_DISABLE.suffix)
        assertThat(secrets.pendingStatusColor).isEqualTo(pendingLanguageChangeColor(PendingLanguageChange.WILL_DISABLE))
        assertThat(secrets.canToggle).isTrue()
        assertThat(secrets.checkboxAppearsDisabled).isFalse()
        assertThat(secrets.nameAppearsDisabled).isFalse()
        assertThat(secrets.tooltip).isNull()
        val python = languages.row("Python")
        assertThat(python.enabled).isTrue()
        assertThat(python.status).isEqualTo("Disabled")
        assertThat(python.pendingStatus).isEqualTo(PendingLanguageChange.WILL_ENABLE.suffix)
        assertThat(python.pendingStatusColor).isEqualTo(pendingLanguageChangeColor(PendingLanguageChange.WILL_ENABLE))
        assertThat(languages.rows.map { it.name }).containsExactlyElementsOf(orderBefore)

        settings.save()
        settings.close()

        val reopened = openLoadedSettings().enabledLanguagesTab.rows
        val selected = reopened.filter { it.enabled }.map { it.name }
        val optional = reopened.filter { !it.enabled && it.status != "Only with Cloud or Server" }.map { it.name }
        val connectedOnly = reopened.filter { it.status == "Only with Cloud or Server" }.map { it.name }
        val expectedSelected = (EnabledLanguages.defaultEnabledLanguages()
            .map { SonarLanguage.valueOf(it.name).getName() }
            .filter { it != "Secrets" } + "Python")
            .distinct()
            .sortedWith(String.CASE_INSENSITIVE_ORDER)

        assertThat(selected).containsExactlyElementsOf(expectedSelected)
        assertThat(selected).contains("Python").doesNotContain("Secrets")
        assertThat(selected).isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER)
        assertThat(optional).contains("Secrets").isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER)
        assertThat(connectedOnly).isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER)
        assertThat(reopened.map { it.name }).containsExactlyElementsOf(selected + optional + connectedOnly)
    }

    @Test
    fun should_leave_optional_languages_unchecked_and_disabled_when_nothing_is_saved() {
        val languages = openLanguages()

        val python = languages.row("Python")
        assertThat(python.enabled).isFalse()
        assertThat(python.status).isEqualTo("Disabled")
        assertThat(python.statusColor).isEqualTo(python.nameColor)
        assertThat(languages.rows.filter { it.status == "Disabled" }).allSatisfy {
            assertThat(it.statusColor).isEqualTo(it.nameColor)
        }
        assertThat(languages.rows.filter { it.status == "Only with Cloud or Server" }).allSatisfy {
            assertThat(it.statusColor).isEqualTo(it.nameColor)
            assertThat(it.statusColor).isNotEqualTo(python.statusColor)
        }
        assertThat(languages.row("Secrets").status).isNotEqualTo("Disabled")
    }

    @Test
    fun should_save_an_optional_language_and_show_it_checked_again() {
        val settings = openLoadedSettings()
        settings.enabledLanguagesTab.setEnabled("Python", true)
        settings.save()
        settings.close()

        val reopened = openLoadedSettings()
        assertThat(getGlobalSettings().enabledLanguageNames).contains("PYTHON")
        assertThat(reopened.enabledLanguagesTab.row("Python").enabled).isTrue()
        assertThat(reopened.enabledLanguagesTab.row("Secrets").enabled).isTrue()
    }

    @Test
    fun should_fetch_the_statuses_after_the_backend_got_the_new_selection_on_apply() {
        val settings = openLoadedSettings()
        val languages = settings.enabledLanguagesTab
        assertThat(languages.row("Python").status).isEqualTo("Disabled")
        languages.setEnabled("Python", true)

        settings.save()

        awaitUntilAsserted {
            val python = languages.row("Python")
            assertThat(python.enabled).isTrue()
            assertThat(python.pendingStatus).isNull()
            assertThat(python.status).isNotEqualTo("Disabled")
        }
    }

    @Test
    fun should_show_a_connected_only_language_as_unavailable_in_standalone_mode() {
        val languages = openLanguages()

        publishFromBackend(status(Language.AZUREPIPELINES, "Azure Pipelines", PluginStateDto.DISABLED, ArtifactSourceDto.EMBEDDED))

        awaitUntilAsserted {
            val azure = languages.row("Azure Pipelines")
            assertThat(azure.enabled).isFalse()
            assertThat(azure.canToggle).isFalse()
            assertThat(azure.checkboxAppearsDisabled).isTrue()
            assertThat(azure.nameAppearsDisabled).isTrue()
            assertThat(azure.status).isEqualTo("Only with Cloud or Server")
            assertThat(azure.statusColor).isEqualTo(azure.nameColor)
            assertThat(azure.statusColor).isEqualTo(UIUtil.getLabelDisabledForeground())
            assertThat(azure.pendingStatus).isNull()
            assertThat(languages.row("Python").canToggle).isTrue()
            assertThat(languages.row("Python").nameAppearsDisabled).isFalse()
        }
    }

    @Test
    fun should_switch_to_the_settings_tab_when_setting_up_a_connection_from_the_banner() {
        val settings = openLoadedSettings()
        val languages = settings.enabledLanguagesTab
        assertThat(settings.selectedTabTitle).isEqualTo("Enabled Languages")

        languages.clickSetUpConnection()

        assertThat(settings.selectedTabTitle).isEqualTo("Settings")
    }

    @Test
    fun should_keep_following_the_defaults_when_the_selection_is_unchanged() {
        val settings = openLoadedSettings()
        settings.enabledLanguagesTab.setEnabled("Python", true)
        settings.enabledLanguagesTab.setEnabled("Python", false)

        settings.save()

        assertThat(getGlobalSettings().enabledLanguageNames).isNull()
    }

    @Test
    fun should_keep_an_explicit_selection_when_it_returns_to_the_defaults() {
        val settings = openLoadedSettings()
        settings.enabledLanguagesTab.setEnabled("Python", true)
        settings.save()
        awaitUntilAsserted {
            assertThat(settings.enabledLanguagesTab.row("Python").enabled).isTrue()
        }
        settings.enabledLanguagesTab.setEnabled("Python", false)
        settings.save()

        assertThat(getGlobalSettings().enabledLanguageNames).isNotNull.doesNotContain("PYTHON")
        awaitUntilAsserted {
            assertThat(settings.enabledLanguagesTab.row("Python").enabled).isFalse()
            assertThat(settings.enabledLanguagesTab.row("Python").status).isEqualTo("Disabled")
        }
    }

    @Test
    fun should_show_installing_then_active_while_the_settings_dialog_is_open() {
        val languages = openLanguages()
        val names = languages.rows.map { it.name }

        whileSettingsDialogIsOpen {
            publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.DOWNLOADING, ArtifactSourceDto.ON_DEMAND))
            val installing = languages.row("Secrets")
            assertThat(installing.status).isEqualTo("Installing...")
            assertThat(installing.statusColor).isEqualTo(statusColor(PluginStateDto.DOWNLOADING, UIUtil.getLabelForeground()))
            assertThat(languages.rows.map { it.status }).doesNotContain("Downloading…", "Downloading...")

            publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.ACTIVE, ArtifactSourceDto.ON_DEMAND))
            val active = languages.row("Secrets")
            assertThat(active.status).isEqualTo("Active")
            assertThat(active.statusColor).isEqualTo(statusColor(PluginStateDto.ACTIVE, UIUtil.getLabelForeground()))
            assertThat(active.enabled).isTrue()
            assertThat(languages.row("Text").enabled).isTrue()
            assertThat(languages.row("Python").status).isEqualTo("Disabled")
            assertThat(languages.rows.map { it.name }).containsExactlyElementsOf(names)
        }
    }

    @Test
    fun should_replace_installing_with_failed_while_the_settings_dialog_is_open() {
        val languages = openLanguages()

        whileSettingsDialogIsOpen {
            publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.DOWNLOADING, ArtifactSourceDto.ON_DEMAND))
            assertThat(languages.row("Secrets").status).isEqualTo("Installing...")

            publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))
            val failed = languages.row("Secrets")
            assertThat(failed.status).isEqualTo("Failed")
            assertThat(failed.statusColor).isEqualTo(statusColor(PluginStateDto.FAILED, UIUtil.getLabelForeground()))
            assertThat(failed.enabled).isTrue()
            assertThat(languages.row("Python").enabled).isFalse()
            assertThat(languages.row("Python").status).isEqualTo("Disabled")
            assertThat(languages.rows.map { it.name }).contains("Secrets", "Text", "Python")
        }
    }

    @Test
    fun should_update_several_languages_from_one_standalone_notification() {
        val languages = openLanguages()
        val names = languages.rows.map { it.name }

        whileSettingsDialogIsOpen {
            publishFromBackend(
                status(Language.SECRETS, "Secrets", PluginStateDto.ACTIVE, ArtifactSourceDto.ON_DEMAND),
                status(Language.TEXT, "Text", PluginStateDto.SYNCED, ArtifactSourceDto.EMBEDDED),
            )

            assertThat(languages.row("Secrets").status).isEqualTo("Active")
            assertThat(languages.row("Secrets").statusColor).isEqualTo(statusColor(PluginStateDto.ACTIVE, UIUtil.getLabelForeground()))
            val text = languages.row("Text")
            assertThat(text.status).isEqualTo("Synced")
            assertThat(text.status).isNotEqualTo("Installing...")
            assertThat(text.statusColor).isEqualTo(statusColor(PluginStateDto.SYNCED, UIUtil.getLabelForeground()))
            assertThat(languages.row("Python").status).isEqualTo("Disabled")
            assertThat(languages.rows.map { it.name }).containsExactlyElementsOf(names)
        }
    }

    @Test
    fun should_keep_the_standalone_status_when_a_project_notification_arrives() {
        val languages = openLanguages()
        val names = languages.rows.map { it.name }

        whileSettingsDialogIsOpen {
            publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.ACTIVE, ArtifactSourceDto.ON_DEMAND))
            assertThat(languages.row("Secrets").status).isEqualTo("Active")

            publishFromBackend(
                BackendService.projectId(project),
                status(Language.SECRETS, "Secrets", PluginStateDto.DOWNLOADING, ArtifactSourceDto.ON_DEMAND),
            )
            publishFromBackend(
                "another-project",
                status(Language.TEXT, "Text", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND),
            )
            publishFromBackend(BackendService.projectId(project))

            assertThat(languages.row("Secrets").status).isEqualTo("Active")
            assertThat(languages.row("Text").status).isNotEqualTo("Failed")
            assertThat(languages.rows.map { it.name }).containsExactlyElementsOf(names)
        }
    }

    @Test
    fun should_keep_rows_when_a_standalone_notification_changes_nothing() {
        val languages = openLanguages()
        val before = languages.rows.map { it.name to it.status }

        whileSettingsDialogIsOpen {
            publishFromBackend()
            publishFromBackend(status(null, "OmniSharp", PluginStateDto.ACTIVE, ArtifactSourceDto.ON_DEMAND))

            assertThat(languages.rows.map { it.name to it.status }).containsExactlyElementsOf(before)
        }
    }

    @Test
    fun should_leave_an_unsaved_language_disabled_when_a_status_notification_arrives() {
        val languages = openLanguages()
        languages.setEnabled("Python", true)

        whileSettingsDialogIsOpen {
            publishFromBackend(
                status(Language.SECRETS, "Secrets", PluginStateDto.DOWNLOADING, ArtifactSourceDto.ON_DEMAND),
                status(Language.PYTHON, "Python", PluginStateDto.ACTIVE, ArtifactSourceDto.EMBEDDED),
            )

            assertThat(languages.row("Secrets").status).isEqualTo("Installing...")
            val python = languages.row("Python")
            assertThat(python.enabled).isTrue()
            assertThat(python.status).isEqualTo("Disabled")
            assertThat(python.pendingStatus).isEqualTo(PendingLanguageChange.WILL_ENABLE.suffix)
        }
    }

    @Test
    fun should_ignore_a_status_notification_after_the_settings_are_closed() {
        val settings = openLoadedSettings()
        val languages = settings.enabledLanguagesTab
        val before = languages.rows.map { it.name to it.status }
        assertThat(languages.row("Secrets").status).isNotEqualTo("Failed")
        settings.close()

        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))

        assertThat(languages.rows.map { it.name to it.status }).containsExactlyElementsOf(before)
    }

    @Test
    fun should_show_each_analyzer_status_for_a_language_the_user_enabled() {
        val settings = openLoadedSettings()
        val languages = settings.enabledLanguagesTab
        languages.setEnabled("Python", true)
        publishFromBackend(Language.PYTHON, "Python", PluginStateDto.DOWNLOADING)
        assertThat(languages.row("Python").status).isEqualTo("Disabled")
        assertThat(languages.row("Python").pendingStatus).isEqualTo(PendingLanguageChange.WILL_ENABLE.suffix)

        settings.save()
        awaitUntilAsserted {
            assertThat(languages.row("Python").enabled).isTrue()
            assertThat(languages.row("Python").pendingStatus).isNull()
        }

        publishFromBackend(Language.PYTHON, "Python", PluginStateDto.DOWNLOADING)
        assertThat(languages.row("Python").status).isEqualTo("Installing...")
        assertThat(languages.row("Python").statusColor).isEqualTo(statusColor(PluginStateDto.DOWNLOADING, UIUtil.getLabelForeground()))

        publishFromBackend(Language.PYTHON, "Python", PluginStateDto.ACTIVE)
        assertThat(languages.row("Python").status).isEqualTo("Active")
        assertThat(languages.row("Python").statusColor).isEqualTo(statusColor(PluginStateDto.ACTIVE, UIUtil.getLabelForeground()))

        publishFromBackend(Language.PYTHON, "Python", PluginStateDto.FAILED)
        assertThat(languages.row("Python").status).isEqualTo("Failed")
        assertThat(languages.row("Python").statusColor).isEqualTo(statusColor(PluginStateDto.FAILED, UIUtil.getLabelForeground()))
        assertThat(languages.row("Secrets").enabled).isTrue()
        assertThat(languages.row("Python").pendingStatus).isNull()
        assertThat(languages.row("Python").canRetry).isFalse()
    }

    @Test
    fun should_offer_retry_only_for_a_failed_on_demand_analyzer_and_retry_it_on_a_single_left_click() {
        val retried = mutableListOf<Language>()
        val languages = openLanguagesWithRetry(retried)

        publishFromBackend(
            status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND),
            status(Language.TEXT, "Text", PluginStateDto.FAILED, ArtifactSourceDto.EMBEDDED),
            status(Language.PYTHON, "Python", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND),
        )

        assertThat(languages.row("Secrets").status).isEqualTo("Failed")
        assertThat(languages.row("Secrets").canRetry).isTrue()
        assertThat(languages.row("Text").status).isEqualTo("Failed")
        assertThat(languages.row("Text").canRetry).isFalse()
        assertThat(languages.row("Python").status).isEqualTo("Disabled")
        assertThat(languages.row("Python").canRetry).isFalse()

        languages.rightClickRetry("Secrets")
        languages.clickStatusText("Secrets")
        assertThat(retried).isEmpty()
        assertThat(languages.row("Secrets").canRetry).isTrue()

        languages.clickRetry("Secrets")
        assertThat(retried).containsExactly(Language.SECRETS)
    }

    @Test
    fun should_retry_once_on_a_double_click() {
        val retried = mutableListOf<Language>()
        val languages = openLanguagesWithRetry(retried)
        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))

        languages.doubleClickRetry("Secrets")

        assertThat(retried).containsExactly(Language.SECRETS)
    }

    @Test
    fun should_hide_retry_right_after_a_click_and_offer_it_again_when_the_analyzer_fails_again() {
        val retried = mutableListOf<Language>()
        val languages = openLanguagesWithRetry(retried)
        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))

        val afterFirstClick = languages.clickRetryTwice("Secrets")

        assertThat(retried).containsExactly(Language.SECRETS)
        assertThat(afterFirstClick.canRetry).isFalse()
        assertThat(afterFirstClick.status).isEqualTo("Retrying...")
        assertThat(languages.cursorType).isEqualTo(Cursor.DEFAULT_CURSOR)

        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.DOWNLOADING, ArtifactSourceDto.ON_DEMAND))
        assertThat(languages.row("Secrets").canRetry).isFalse()
        assertThat(languages.row("Secrets").status).isEqualTo("Installing...")

        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))
        assertThat(languages.row("Secrets").canRetry).isTrue()
        languages.waitOutDoubleClickInterval()
        languages.clickRetry("Secrets")
        assertThat(retried).containsExactly(Language.SECRETS, Language.SECRETS)
    }

    @Test
    fun should_offer_retry_again_when_sending_the_retry_throws() {
        val languages = openLanguagesWithRetry { throw IllegalStateException("backend down") }
        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))

        languages.clickRetry("Secrets")

        awaitUntilAsserted { assertThat(languages.row("Secrets").canRetry).isTrue() }
    }

    @Test
    fun should_offer_retry_again_when_sending_the_retry_fails_later() {
        val request = CompletableFuture<Void>()
        val languages = openLanguagesWithRetry { request }
        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))

        languages.clickRetry("Secrets")
        assertThat(languages.row("Secrets").canRetry).isFalse()

        // The backend is not reachable: the request fails on another thread
        Thread { request.completeExceptionally(IllegalStateException("backend down")) }.start()

        awaitUntilAsserted { assertThat(languages.row("Secrets").canRetry).isTrue() }
    }

    @Test
    fun should_show_a_hand_cursor_only_while_hovering_retry() {
        val languages = openLanguagesWithRetry(mutableListOf())
        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))
        assertThat(languages.cursorType).isEqualTo(Cursor.DEFAULT_CURSOR)

        languages.hoverRetry("Secrets")
        assertThat(languages.cursorType).isEqualTo(Cursor.HAND_CURSOR)

        languages.hoverStatusText("Secrets")
        assertThat(languages.cursorType).isEqualTo(Cursor.DEFAULT_CURSOR)

        languages.hoverRetry("Secrets")
        languages.exitTable()
        assertThat(languages.cursorType).isEqualTo(Cursor.DEFAULT_CURSOR)
    }

    @Test
    fun should_hide_retry_when_the_user_unchecks_a_failed_on_demand_language() {
        val languages = openLanguagesWithRetry(mutableListOf())
        publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.FAILED, ArtifactSourceDto.ON_DEMAND))
        assertThat(languages.row("Secrets").canRetry).isTrue()

        languages.setEnabled("Secrets", false)

        assertThat(languages.row("Secrets").canRetry).isFalse()
        assertThat(languages.row("Secrets").pendingStatus).isEqualTo(PendingLanguageChange.WILL_DISABLE.suffix)
    }

    private fun openLoadedSettings(): SonarLintGlobalSettingsPage {
        val settings = openSqIdeSettings()
        awaitUntilAsserted {
            assertThat(settings.enabledLanguagesTab.rows.map { it.name }).contains("Secrets", "Text", "Python")
        }
        return settings
    }

    private fun openLanguages(): EnabledLanguagesTabPage = openLoadedSettings().enabledLanguagesTab

    /** The tab on its own, laid out so that its cells have the width they have on screen, with [onRetry] instead of the backend. */
    private fun openLanguagesWithRetry(retried: MutableList<Language>): EnabledLanguagesTabPage =
        openLanguagesWithRetry { retried.add(it); CompletableFuture.completedFuture<Void?>(null) }

    private fun openLanguagesWithRetry(onRetry: (Language) -> CompletionStage<*>): EnabledLanguagesTabPage {
        val panel = readOnEdt {
            EnabledLanguagesPanel({}, onRetry).also {
                Disposer.register(testRootDisposable, it)
                it.load(getGlobalSettings())
                it.component.setSize(900, 600)
                layOut(it.component)
            }
        }
        val languages = EnabledLanguagesTabPage(panel.component)
        awaitUntilAsserted {
            assertThat(languages.rows.map { it.name }).contains("Secrets", "Text", "Python")
        }
        return languages
    }

    private fun layOut(component: Component) {
        if (component is Container) {
            component.doLayout()
            component.components.forEach(::layOut)
        }
    }

    private fun whileSettingsDialogIsOpen(check: () -> Unit) {
        val modalDialog = Any()
        LaterInvocator.enterModal(modalDialog)
        try {
            check()
        } finally {
            LaterInvocator.leaveModal(modalDialog)
        }
    }

    private fun publishFromBackend(language: Language, name: String, state: PluginStateDto) {
        publishFromBackend(status(language, name, state, ArtifactSourceDto.EMBEDDED))
    }

    private fun publishFromBackend(scopeId: String, vararg statuses: PluginStatusDto) {
        deliver(scopeId, statuses.toList())
    }

    private fun publishFromBackend(vararg statuses: PluginStatusDto) {
        deliver(null, standaloneSnapshotWith(statuses.toList()))
    }

    /** A pushed status is a snapshot of all the languages: the ones the backend reports now, with [changes] applied. */
    private fun standaloneSnapshotWith(changes: List<PluginStatusDto>): List<PluginStatusDto> {
        val current = getService(BackendService::class.java).getStandalonePluginStatuses().get(30, TimeUnit.SECONDS).pluginStatuses
        val changed = changes.mapNotNull { it.language }.toSet()
        return current.filter { it.language !in changed } + changes
    }

    /** The backend delivers didChangePluginStatuses on its RPC thread, not the EDT. */
    private fun deliver(scopeId: String?, statuses: List<PluginStatusDto>) {
        val error = AtomicReference<Throwable>()
        val delivered = CountDownLatch(1)
        Thread({
            try {
                SonarLintIntelliJClient.didChangePluginStatuses(scopeId, statuses)
            } catch (thrown: Throwable) {
                error.set(thrown)
            } finally {
                delivered.countDown()
            }
        }, "plugin-status-notification").apply { isDaemon = true }.start()
        check(delivered.await(10, TimeUnit.SECONDS)) { "Backend status notification was not delivered" }
        error.get()?.let { throw it }
        UIUtil.dispatchAllInvocationEvents()
    }

    private fun status(language: Language?, name: String, state: PluginStateDto, source: ArtifactSourceDto?): PluginStatusDto =
        PluginStatusDto(language, name, state, source, null, null, null)

}
