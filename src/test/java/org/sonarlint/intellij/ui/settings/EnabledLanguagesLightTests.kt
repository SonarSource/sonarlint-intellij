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
import com.intellij.util.ui.UIUtil
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintUILightTests
import org.sonarlint.intellij.SonarLintIntelliJClient
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.core.EnabledLanguages
import org.sonarsource.sonarlint.core.commons.api.SonarLanguage
import org.sonarlint.intellij.config.project.supported.languages.PendingLanguageChange
import org.sonarlint.intellij.config.project.supported.languages.pendingLanguageChangeColor
import org.sonarlint.intellij.config.project.supported.languages.statusColor
import org.sonarlint.intellij.ui.page.settings.global.EnabledLanguagesTabPage
import org.sonarlint.intellij.ui.page.settings.global.SonarLintGlobalSettingsPage
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.ArtifactSourceDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.GetPluginStatusesResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class EnabledLanguagesLightTests : AbstractSonarLintUILightTests() {

    @BeforeEach
    fun clearStoredLanguageSelection() {
        getGlobalSettings().enabledLanguageNames = null
    }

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
    fun should_keep_the_saved_status_until_the_checkbox_change_is_saved() {
        val languages = openLanguages()
        languages.setEnabled("Python", true)
        publish(Language.PYTHON, "Python", PluginStateDto.ACTIVE)
        awaitUntilAsserted {
            val python = languages.row("Python")
            assertThat(python.enabled).isTrue()
            assertThat(python.status).isEqualTo("Disabled")
            assertThat(python.pendingStatus).isEqualTo(PendingLanguageChange.WILL_ENABLE.suffix)
            assertThat(python.pendingStatusColor).isEqualTo(pendingLanguageChangeColor(PendingLanguageChange.WILL_ENABLE))
        }

        languages.setEnabled("Python", false)

        val python = languages.row("Python")
        assertThat(python.enabled).isFalse()
        assertThat(python.status).isEqualTo("Disabled")
        assertThat(python.pendingStatus).isNull()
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
            assertThat(installing.statusColor).isEqualTo(statusColor(PluginStateDto.DOWNLOADING))
            assertThat(languages.rows.map { it.status }).doesNotContain("Downloading…", "Downloading...")

            publishFromBackend(status(Language.SECRETS, "Secrets", PluginStateDto.ACTIVE, ArtifactSourceDto.ON_DEMAND))
            val active = languages.row("Secrets")
            assertThat(active.status).isEqualTo("Active")
            assertThat(active.statusColor).isEqualTo(statusColor(PluginStateDto.ACTIVE))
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
            assertThat(failed.statusColor).isEqualTo(statusColor(PluginStateDto.FAILED))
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
            assertThat(languages.row("Secrets").statusColor).isEqualTo(statusColor(PluginStateDto.ACTIVE))
            val text = languages.row("Text")
            assertThat(text.status).isEqualTo("Synced")
            assertThat(text.status).isNotEqualTo("Installing...")
            assertThat(text.statusColor).isEqualTo(statusColor(PluginStateDto.SYNCED))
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
    fun should_hide_premium_and_unsupported_languages() {
        val languages = openLanguages()

        whileSettingsDialogIsOpen {
            publishFromBackend(
                status(Language.C, "C", PluginStateDto.PREMIUM, null),
                status(Language.GO, "Go", PluginStateDto.UNSUPPORTED, null),
                status(Language.PYTHON, "Python", PluginStateDto.PREMIUM, null),
            )

            assertThat(languages.rows.map { it.name }).doesNotContain("C", "Go", "Python")
            assertThat(languages.rows.map { it.name }).contains("Secrets", "Text")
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
    fun should_keep_a_newer_notification_when_reloading_statuses_finishes_later() {
        val settings = openLoadedSettings()
        val languages = settings.enabledLanguagesTab
        val names = languages.rows.map { it.name }

        val realBackend = getService(BackendService::class.java)
        val fetched = realBackend.getStandalonePluginStatuses().get(30, TimeUnit.SECONDS)
        assertThat(fetched.pluginStatuses.single { it.language == Language.SECRETS }.state).isNotEqualTo(PluginStateDto.FAILED)
        // Hold the reload fetch back so that it completes only after the push
        val heldFetch = CompletableFuture<GetPluginStatusesResponse>()
        val backend = spy(realBackend)
        // The spy shares the real backend. Disposing it with the test would shut that backend down for later tests.
        doNothing().whenever(backend).dispose()
        doReturn(heldFetch).whenever(backend).getStandalonePluginStatuses()
        replaceApplicationService(BackendService::class.java, backend)

        whileSettingsDialogIsOpen {
            settings.reload()
            publishFromBackend(names.map { name ->
                val state = if (name == "Secrets") PluginStateDto.FAILED else PluginStateDto.ACTIVE
                status(languageNamed(name), name, state, ArtifactSourceDto.EMBEDDED)
            })
            awaitUntilAsserted {
                assertThat(languages.row("Secrets").status).isEqualTo("Failed")
            }
            heldFetch.complete(fetched)

            awaitUntilAsserted {
                assertThat(languages.row("Secrets").status).isEqualTo("Failed")
                assertThat(languages.rows.map { it.name }).containsExactlyInAnyOrderElementsOf(names)
            }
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
    fun should_keep_an_unchecked_language_disabled_when_the_analyzer_reports_active() {
        val languages = openLanguages()

        publish(Language.PYTHON, "Python", PluginStateDto.ACTIVE)

        awaitUntilAsserted {
            assertThat(languages.row("Python").enabled).isFalse()
            assertThat(languages.row("Python").status).isEqualTo("Disabled")
        }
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
        assertThat(languages.row("Python").statusColor).isEqualTo(statusColor(PluginStateDto.DOWNLOADING))

        publishFromBackend(Language.PYTHON, "Python", PluginStateDto.ACTIVE)
        assertThat(languages.row("Python").status).isEqualTo("Active")
        assertThat(languages.row("Python").statusColor).isEqualTo(statusColor(PluginStateDto.ACTIVE))

        publishFromBackend(Language.PYTHON, "Python", PluginStateDto.FAILED)
        assertThat(languages.row("Python").status).isEqualTo("Failed")
        assertThat(languages.row("Python").statusColor).isEqualTo(statusColor(PluginStateDto.FAILED))
        assertThat(languages.row("Secrets").enabled).isTrue()
        assertThat(languages.row("Python").pendingStatus).isNull()
        assertThat(languages.row("Python").canRetry).isFalse()
    }

    private fun openLoadedSettings(): SonarLintGlobalSettingsPage {
        val settings = openSqIdeSettings()
        awaitUntilAsserted {
            assertThat(settings.enabledLanguagesTab.rows.map { it.name }).contains("Secrets", "Text", "Python")
        }
        return settings
    }

    private fun openLanguages(): EnabledLanguagesTabPage = openLoadedSettings().enabledLanguagesTab

    private fun whileSettingsDialogIsOpen(check: () -> Unit) {
        val modalDialog = Any()
        LaterInvocator.enterModal(modalDialog)
        try {
            check()
        } finally {
            LaterInvocator.leaveModal(modalDialog)
        }
    }

    /** Standalone statuses are delivered with a null scope id, including when no project is open. */
    private fun publish(language: Language, name: String, state: PluginStateDto) {
        SonarLintIntelliJClient.didChangePluginStatuses(null, listOf(status(language, name, state, ArtifactSourceDto.EMBEDDED)))
    }

    private fun publishFromBackend(language: Language, name: String, state: PluginStateDto) {
        publishFromBackend(status(language, name, state, ArtifactSourceDto.EMBEDDED))
    }

    private fun publishFromBackend(scopeId: String, vararg statuses: PluginStatusDto) {
        deliver(scopeId, statuses.toList())
    }

    private fun publishFromBackend(vararg statuses: PluginStatusDto) {
        deliver(null, statuses.toList())
    }

    private fun publishFromBackend(statuses: List<PluginStatusDto>) {
        deliver(null, statuses)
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

    private fun languageNamed(pluginName: String): Language {
        val match = SonarLanguage.values().first { it.getName() == pluginName }
        return Language.valueOf(match.name)
    }
}
