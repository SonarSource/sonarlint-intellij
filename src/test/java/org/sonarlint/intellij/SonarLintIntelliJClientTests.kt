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
import com.intellij.openapi.project.guessModuleDir
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.UIUtil
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.tuple
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import org.sonarlint.intellij.actions.OpenTrackedLinkAction
import org.sonarlint.intellij.actions.RestartBackendNotificationAction
import org.sonarlint.intellij.actions.SonarLintToolWindow
import org.sonarlint.intellij.ai.McpConfigurationCoordinator
import org.sonarlint.intellij.config.global.ServerConnection
import org.sonarlint.intellij.config.global.credentials.CredentialsService
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.core.LanguageEnablement
import org.sonarlint.intellij.finding.sca.DependencyRisksCache
import org.sonarlint.intellij.finding.sca.aDependencyRiskDto
import org.sonarlint.intellij.messages.PLUGIN_STATUS_CHANGE_TOPIC
import org.sonarlint.intellij.messages.PluginStatusChangeListener
import org.sonarlint.intellij.notifications.GenerateTokenAction
import org.sonarlint.intellij.notifications.OpenProjectSettingsAction
import org.sonarlint.intellij.notifications.OpenSupportedLanguagesPanelAction
import org.sonarlint.intellij.promotion.UtmParameters
import org.sonarsource.sonarlint.core.rpc.client.ConfigScopeNotFoundException
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.binding.BindingSuggestionDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.binding.BindingSuggestionOrigin
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.tracking.DependencyRiskDto
import org.sonarsource.sonarlint.core.rpc.protocol.client.embeddedserver.EmbeddedServerStartedParams
import org.sonarsource.sonarlint.core.rpc.protocol.client.message.MessageActionItem
import org.sonarsource.sonarlint.core.rpc.protocol.client.message.MessageType
import org.sonarsource.sonarlint.core.rpc.protocol.client.plugin.DidSkipLoadingPluginParams
import org.sonarsource.sonarlint.core.rpc.protocol.client.language.LanguageEnablementTrigger
import org.sonarsource.sonarlint.core.rpc.protocol.common.ClientFileDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Either
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language
import org.sonarsource.sonarlint.core.rpc.protocol.common.TokenDto

class SonarLintIntelliJClientTests : AbstractSonarLintLightTests() {
    lateinit var client: SonarLintIntelliJClient

    @BeforeEach
    fun prepare() {
        // Important as this starts the notification manager service
        clearNotifications()
        client = SonarLintIntelliJClient
    }

    @Test
    fun it_should_refresh_mcp_configs_with_the_announced_embedded_server_port() {
        val coordinator = mock(McpConfigurationCoordinator::class.java)
        replaceApplicationService(McpConfigurationCoordinator::class.java, coordinator)

        client.embeddedServerStarted(EmbeddedServerStartedParams(64121))

        verify(coordinator).embeddedServerStarted(64121)
    }

    @Test
    fun it_should_get_credentials_for_an_unapplied_connection() {
        globalSettings.serverConnections = emptyList()
        val draft = ServerConnection.newBuilder().setName("draft").setHostUrl("https://example.org").build()
        val backendService = mock(BackendService::class.java)
        val credentialsService = mock(CredentialsService::class.java)
        replaceApplicationService(BackendService::class.java, backendService)
        replaceApplicationService(CredentialsService::class.java, credentialsService)
        whenever(backendService.getCurrentConnection("draft")).thenReturn(draft)
        whenever(credentialsService.getCredentials(draft)).thenReturn(Either.forLeft(TokenDto("draft-token")))

        assertThat(client.getCredentials("draft").left).isEqualTo(TokenDto("draft-token"))
        verify(credentialsService).getCredentials(draft)
    }

    @Test
    fun it_should_still_get_credentials_for_an_applied_connection() {
        val applied = ServerConnection.newBuilder().setName("connection").setHostUrl("https://example.org").build()
        globalSettings.serverConnections = listOf(applied)
        val backendService = mock(BackendService::class.java)
        val credentialsService = mock(CredentialsService::class.java)
        replaceApplicationService(BackendService::class.java, backendService)
        replaceApplicationService(CredentialsService::class.java, credentialsService)
        whenever(credentialsService.getCredentials(applied)).thenReturn(Either.forLeft(TokenDto("applied-token")))

        assertThat(client.getCredentials("connection").left).isEqualTo(TokenDto("applied-token"))
        verify(credentialsService).getCredentials(applied)
    }

    @Test
    fun it_should_prefer_an_edited_draft_over_the_applied_connection_for_credentials() {
        val applied = ServerConnection.newBuilder().setName("connection").setHostUrl("https://old.example.org").build()
        val draft = ServerConnection.newBuilder().setName("connection").setHostUrl("https://new.example.org").build()
        globalSettings.serverConnections = listOf(applied)
        val backendService = mock(BackendService::class.java)
        val credentialsService = mock(CredentialsService::class.java)
        replaceApplicationService(BackendService::class.java, backendService)
        replaceApplicationService(CredentialsService::class.java, credentialsService)
        whenever(backendService.getCurrentConnection("connection")).thenReturn(draft)
        whenever(credentialsService.getCredentials(draft)).thenReturn(Either.forLeft(TokenDto("edited-token")))

        assertThat(client.getCredentials("connection").left).isEqualTo(TokenDto("edited-token"))
        verify(credentialsService).getCredentials(draft)
    }

    @Test
    fun it_should_not_list_files_if_project_does_not_exist() {
        val result = client.listFiles("blah")

        assertThat(result).isEmpty()
    }

    @Test
    fun it_should_not_list_files_if_project_does_not_have_any() {
        val result = runFixtureIo { client.listFiles(projectBackendId) }

        assertThat(result).isEmpty()
    }

    @Test
    fun it_should_find_files_if_project_has_one_with_matching_name() {
        myFixture.configureByFile("file.properties")

        val result = runFixtureIo { client.listFiles(projectBackendId) }

        assertThat(result).extracting(ClientFileDto::getIdeRelativePath, ClientFileDto::getContent)
            .containsOnly(tuple(Paths.get("file.properties"), null))
    }

    @Test
    fun it_should_find_files_if_project_has_one_modified_in_editor_and_matching_name() {
        myFixture.configureByFile("file.properties")
        myFixture.type("pre")

        val result = runFixtureIo { client.listFiles(projectBackendId) }

        assertThat(result).extracting(ClientFileDto::getIdeRelativePath, ClientFileDto::getContent)
            .containsOnly(tuple(Paths.get("file.properties"), null))
    }

    @Test
    fun it_should_find_files_with_content_if_specific_property_file() {
        myFixture.configureByFile("sonar-project.properties")

        val result = runFixtureIo { client.listFiles(projectBackendId) }

        assertThat(result).extracting(ClientFileDto::getIdeRelativePath, ClientFileDto::getContent)
            .containsOnly(tuple(Paths.get("sonar-project.properties"), "content=hey\n"))
    }

    @Test
    fun it_should_find_files_with_content_if_specific_property_file_and_has_one_modified_in_editor() {
        myFixture.configureByFile("sonar-project.properties")
        myFixture.type("pre")

        val result = runFixtureIo { client.listFiles(projectBackendId) }

        assertThat(result).extracting(ClientFileDto::getIdeRelativePath, ClientFileDto::getContent)
            .containsOnly(tuple(Paths.get("sonar-project.properties"), "precontent=hey\n"))
    }

    @Test
    fun it_should_suggest_exact_binding_if_there_is_one_suggestion() {
        globalSettings.serverConnections = listOf(ServerConnection.newBuilder().setName("connectionId").build())

        client.suggestBinding(
            mapOf(
                projectBackendId to listOf(BindingSuggestionDto("connectionId", "projectKey", "projectName", BindingSuggestionOrigin.PROPERTIES_FILE))
            )
        )

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "<b>SonarQube for IDE suggestions</b>", "Bind this project to 'projectName' on 'connectionId'?"
            )
        )
    }

    @Test
    fun it_should_suggest_binding_config_if_there_is_no_suggestion() {
        globalSettings.serverConnections = listOf(ServerConnection.newBuilder().setName("connectionId").build())

        client.suggestBinding(mapOf(projectBackendId to emptyList()))

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "<b>SonarQube for IDE suggestions</b>",
                "Bind this project to SonarQube (Server, Cloud)?"
            )
        )
    }

    @Test
    fun it_should_suggest_binding_config_if_there_is_are_several_suggestions() {
        globalSettings.serverConnections = listOf(ServerConnection.newBuilder().setName("connectionId").build())

        client.suggestBinding(
            mapOf(
                projectBackendId to listOf(
                    BindingSuggestionDto("connectionId", "projectKey", "projectName", BindingSuggestionOrigin.PROPERTIES_FILE),
                    BindingSuggestionDto("connectionId", "projectKey2", "projectName2", BindingSuggestionOrigin.PROPERTIES_FILE)
                )
            )
        )

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "<b>SonarQube for IDE suggestions</b>",
                "Bind this project to SonarQube (Server, Cloud)?"
            )
        )
    }

    @Test
    fun it_should_not_suggest_binding_if_the_project_is_unknown() {
        globalSettings.serverConnections = listOf(ServerConnection.newBuilder().setName("connectionId").build())

        client.suggestBinding(
            mapOf(
                "wrongProjectId" to listOf(
                    BindingSuggestionDto("connectionId", "projectKey", "projectName", BindingSuggestionOrigin.PROPERTIES_FILE),
                    BindingSuggestionDto("connectionId", "projectKey2", "projectName2", BindingSuggestionOrigin.PROPERTIES_FILE)
                )
            )
        )

        assertThat(projectNotifications).isEmpty()
    }

    @Test
    fun it_should_not_suggest_binding_if_the_suggestions_are_disabled_by_user() {
        globalSettings.serverConnections = listOf(ServerConnection.newBuilder().setName("connectionId").build())
        projectSettings.isBindingSuggestionsEnabled = false

        client.suggestBinding(
            mapOf(
                "wrongProjectId" to listOf(
                    BindingSuggestionDto("connectionId", "projectKey", "projectName", BindingSuggestionOrigin.PROPERTIES_FILE),
                    BindingSuggestionDto("connectionId", "projectKey2", "projectName2", BindingSuggestionOrigin.PROPERTIES_FILE)
                )
            )
        )

        assertThat(projectNotifications).isEmpty()
    }

    @Test
    fun it_should_returns_host_info() {
        assertThat(client.clientLiveDescription).isEqualTo("2024.2 (Community Edition) - " + project.name)
    }

    @Test
    fun it_should_show_message_as_notification() {
        client.showMessage(MessageType.WARNING, "Some message")

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "",
                "Some message"
            )
        )
    }

    @Test
    fun should_notify_unsatisfied_jre() {
        client.didSkipLoadingPlugin(projectBackendId, Language.JAVA, DidSkipLoadingPluginParams.SkipReason.UNSATISFIED_JRE, "1.0", "0.2")

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "<b>SonarQube for IDE failed to analyze Java code</b>",
                "SonarQube for IDE requires Java runtime version 1.0 or later to analyze Java code. Current version is 0.2."
            )
        )
    }

    @Test
    fun should_notify_unsatisfied_node_js() {
        client.didSkipLoadingPlugin(projectBackendId, Language.JS, DidSkipLoadingPluginParams.SkipReason.UNSATISFIED_NODE_JS, "1.0", "0.2")

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "<b>SonarQube for IDE failed to analyze JavaScript code</b>",
                "SonarQube for IDE requires Node.js runtime version 1.0 or later to analyze JavaScript code. " +
                    "Current version is 0.2.<br>Please configure the Node.js path in the SonarQube for IDE settings."
            )
        )
    }

    @Test
    fun should_notify_detected_secret() {
        client.didDetectSecret(projectBackendId)

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "SonarQube for IDE: secret(s) detected",
                "SonarQube for IDE detected some secrets in one of the open files. " +
                    "We strongly advise you to review those secrets and ensure they are not committed into repositories. " +
                    "Please refer to the SonarQube for IDE tool window for more information."
            )
        )
    }

    @Test
    fun should_publish_a_project_plugin_status_once_with_its_scope() {
        var notifications = 0
        val connection = ApplicationManager.getApplication().messageBus.connect(testRootDisposable)
        connection.subscribe(PLUGIN_STATUS_CHANGE_TOPIC, PluginStatusChangeListener { scopeId, _ ->
            assertThat(scopeId).isEqualTo(projectBackendId)
            notifications++
        })

        client.didChangePluginStatuses(projectBackendId, emptyList())

        assertThat(notifications).isEqualTo(1)
    }

    @Test
    fun should_publish_a_standalone_plugin_status_once_for_the_settings_dialog() {
        var notifications = 0
        val connection = ApplicationManager.getApplication().messageBus.connect(testRootDisposable)
        connection.subscribe(PLUGIN_STATUS_CHANGE_TOPIC, PluginStatusChangeListener { scopeId, _ ->
            assertThat(scopeId).isNull()
            notifications++
        })

        client.didChangePluginStatuses(null, emptyList())

        assertThat(notifications).isEqualTo(1)
    }

    @Test
    fun should_notify_failed_plugin_statuses() {
        client.didChangePluginStatuses(projectBackendId, listOf(PluginStatusDto(Language.PYTHON, "Python", PluginStateDto.FAILED, null, null, null, null)))

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "",
                "The Python analyzer is unavailable. See logs for more details."
            )
        )
        assertThat(projectNotifications[0].actions).hasSize(2)
        assertThat(projectNotifications[0].actions[0]).isInstanceOf(OpenSupportedLanguagesPanelAction::class.java)
        assertThat(projectNotifications[0].actions[1]).isInstanceOf(RestartBackendNotificationAction::class.java)
    }

    @Test
    fun should_aggregate_failed_plugin_statuses_when_multiple_analyzers_fail() {
        client.didChangePluginStatuses(
            projectBackendId,
            listOf(
                PluginStatusDto(Language.PYTHON, "Python", PluginStateDto.FAILED, null, null, null, null),
                PluginStatusDto(Language.JS, "JavaScript", PluginStateDto.FAILED, null, null, null, null),
            )
        )

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "",
                "Some analyzers are unavailable: Python, JavaScript. See logs for more details."
            )
        )
        assertThat(projectNotifications[0].actions).hasSize(2)
        assertThat(projectNotifications[0].actions[0]).isInstanceOf(OpenSupportedLanguagesPanelAction::class.java)
        assertThat(projectNotifications[0].actions[1]).isInstanceOf(RestartBackendNotificationAction::class.java)
    }

    @Test
    fun should_not_notify_non_failed_plugin_statuses() {
        client.didChangePluginStatuses(projectBackendId, listOf(PluginStatusDto(Language.PYTHON, "Python", PluginStateDto.SYNCED, null, null, null, null)))

        assertThat(projectNotifications).isEmpty()
    }

    @Test
    fun should_open_enabled_languages_settings_from_the_file_suggestion() {
        startWithoutLanguageSuggestions()
        client.suggestEnablingLanguages(projectBackendId, setOf(Language.PYTHON), LanguageEnablementTrigger.FILE_OPENED)

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "SonarQube for IDE - language detected",
                "We detected the usage of Python. Would you like to enable this language for analysis?"
            )
        )
        assertThat(projectNotifications[0].groupId).isEqualTo("SonarQube for IDE: Language Suggestions")
        assertThat(projectNotifications[0].isImportant).isTrue()
        val actions = projectNotifications[0].actions
        assertThat(actions.map { it.templatePresentation.text }).containsExactly("Enable", "Manage languages", "Don't ask again")

        val showSettings = mock(ShowSettingsUtil::class.java)
        replaceApplicationService(ShowSettingsUtil::class.java, showSettings)
        var selectedTab: String? = null
        whenever(showSettings.editConfigurable(eq(project), any<Configurable>(), any<Runnable>())).thenAnswer { invocation ->
            val configurable = invocation.getArgument<Configurable>(1)
            val component = configurable.createComponent()
            invocation.getArgument<Runnable>(2).run()
            val tabs = UIUtil.findComponentOfType(component, JBTabbedPane::class.java)
            selectedTab = tabs?.getTitleAt(tabs.selectedIndex)
            false
        }

        ApplicationManager.getApplication().invokeAndWait {
            (actions[1] as NotificationAction).actionPerformed(SonarLintTestUtils.createAnActionEvent(project), projectNotifications[0])
        }

        assertThat(selectedTab).isEqualTo("Enabled Languages")
        assertThat(globalSettings.isLanguageSuggestionDismissed(Language.PYTHON)).isFalse()
    }

    @Test
    fun should_close_the_language_suggestion_when_the_user_chooses() {
        startWithoutLanguageSuggestions()
        client.suggestEnablingLanguages(projectBackendId, setOf(Language.PYTHON), LanguageEnablementTrigger.FILE_OPENED)
        val enableNotification = projectNotifications.single()

        performNotificationAction(enableNotification, "Enable")

        assertThat(enableNotification.isExpired).isTrue()
        assertThat(globalSettings.enabledLanguages).contains(Language.PYTHON)
        assertThat(globalSettings.isLanguageSuggestionDismissed(Language.PYTHON)).isTrue()

        client.suggestEnablingLanguages(projectBackendId, setOf(Language.JS), LanguageEnablementTrigger.FILE_OPENED)
        val dismissNotification = projectNotifications.single { !it.isExpired }
        val enabledBeforeDismiss = globalSettings.enabledLanguages

        performNotificationAction(dismissNotification, "Don't ask again")

        assertThat(dismissNotification.isExpired).isTrue()
        assertThat(globalSettings.isLanguageSuggestionDismissed(Language.JS)).isTrue()
        assertThat(globalSettings.enabledLanguages).isEqualTo(enabledBeforeDismiss)
    }

    @Test
    fun should_ask_to_enable_every_detected_language() {
        startWithoutLanguageSuggestions()
        client.suggestEnablingLanguages(projectBackendId, setOf(Language.JS, Language.PYTHON), LanguageEnablementTrigger.PROJECT_FILES)

        val first = projectNotifications.single()
        assertThat(first.title).isEqualTo("SonarQube for IDE - languages detected")
        assertThat(first.content).isEqualTo("We detected the usage of JavaScript and Python. Would you like to enable these languages for analysis?")

        client.suggestEnablingLanguages(
            projectBackendId,
            setOf(Language.RUBY, Language.JS, Language.PYTHON),
            LanguageEnablementTrigger.FILE_OPENED
        )

        assertThat(first.isExpired).isTrue()
        assertThat(projectNotifications.filter { !it.isExpired }).extracting("title", "content").containsExactly(
            tuple(
                "SonarQube for IDE - languages detected",
                "We detected the usage of JavaScript, Python and Ruby. Would you like to enable these languages for analysis?"
            )
        )
    }

    @Test
    fun should_keep_the_languages_of_an_unanswered_suggestion_when_the_backend_suggests_another() {
        startWithoutLanguageSuggestions()
        client.suggestEnablingLanguages(projectBackendId, setOf(Language.JS), LanguageEnablementTrigger.PROJECT_FILES)
        val first = projectNotifications.single()

        // The backend suggests each language once per session, so the second callback only carries the new language
        client.suggestEnablingLanguages(projectBackendId, setOf(Language.RUBY), LanguageEnablementTrigger.FILE_OPENED)

        assertThat(first.isExpired).isTrue()
        val second = projectNotifications.single { !it.isExpired }
        assertThat(second.content).isEqualTo("We detected the usage of JavaScript and Ruby. Would you like to enable these languages for analysis?")

        performNotificationAction(second, "Don't ask again")

        assertThat(globalSettings.isLanguageSuggestionDismissed(Language.JS)).isTrue()
        assertThat(globalSettings.isLanguageSuggestionDismissed(Language.RUBY)).isTrue()
    }

    @Test
    fun should_not_suggest_again_the_languages_of_an_answered_suggestion() {
        startWithoutLanguageSuggestions()
        client.suggestEnablingLanguages(projectBackendId, setOf(Language.JS), LanguageEnablementTrigger.PROJECT_FILES)
        projectNotifications.single().expire()

        client.suggestEnablingLanguages(projectBackendId, setOf(Language.RUBY), LanguageEnablementTrigger.FILE_OPENED)

        assertThat(projectNotifications.single { !it.isExpired }.content)
            .isEqualTo("We detected the usage of Ruby. Would you like to enable this language for analysis?")
    }

    @Test
    fun should_not_carry_over_a_suggested_language_enabled_meanwhile() {
        startWithoutLanguageSuggestions()
        client.suggestEnablingLanguages(projectBackendId, setOf(Language.PYTHON), LanguageEnablementTrigger.PROJECT_FILES)
        // The user enables Python from the settings, outside the notification
        LanguageEnablement.setEnabled(Language.PYTHON, true)

        client.suggestEnablingLanguages(projectBackendId, setOf(Language.JS), LanguageEnablementTrigger.FILE_OPENED)

        assertThat(projectNotifications.single { !it.isExpired }.content)
            .isEqualTo("We detected the usage of JavaScript. Would you like to enable this language for analysis?")
    }

    @Test
    fun should_promote_extra_languages() {
        client.promoteExtraEnabledLanguagesInConnectedMode(projectBackendId, setOf(Language.ANSIBLE, Language.SCALA))

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "<b>SonarQube for IDE suggestions</b>",
                "Enable Ansible / Scala analysis by connecting your project"
            )
        )
    }

    @Test
    fun should_promote_languages_with_utm_params() {
        client.promoteExtraEnabledLanguagesInConnectedMode(projectBackendId, setOf(Language.ANSIBLE, Language.SCALA))
        val action = projectNotifications[0].actions[0]

        assertThat(action).isInstanceOf(OpenTrackedLinkAction::class.java)
        assertThat((action as OpenTrackedLinkAction).utmParameters).isEqualTo(UtmParameters.ENABLE_LANGUAGE_ANALYSIS)
    }

    @Test
    fun should_find_project_basedir_on_disk_when_the_ide_directory_is_not() {
        assertThat(Paths.get(project.guessProjectDir()!!.path)).doesNotExist()

        // Windows can spell the temp directory with a short name, so compare real paths.
        assertThat(client.getBaseDir(projectBackendId).toRealPath()).isEqualTo(analysisSourceRoot().toRealPath())
    }

    @Test
    fun should_find_module_basedir_on_disk_when_the_ide_directory_is_not() {
        assertThat(Paths.get(module.guessModuleDir()!!.path)).doesNotExist()

        // Windows can spell the temp directory with a short name, so compare real paths.
        assertThat(client.getBaseDir(BackendService.moduleId(module)).toRealPath()).isEqualTo(analysisSourceRoot().toRealPath())
    }

    @Test
    fun should_use_the_ide_directory_when_it_is_a_folder_on_disk_without_reading_content_roots() {
        val folder = analysisSourceRoot()
        val ideDirectory = runFixtureIo { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(folder) }

        val baseDir = client.resolveBaseDir(project, ideDirectory) { throw AssertionError("content roots must not be read") }

        assertThat(baseDir.toRealPath()).isEqualTo(folder.toRealPath())
    }

    @Test
    fun should_fall_back_to_the_ide_directory_when_no_content_root_is_on_disk() {
        val ideDirectory = project.guessProjectDir()!!

        val baseDir = client.resolveBaseDir(project, ideDirectory) { emptyArray() }

        assertThat(baseDir).isEqualTo(Paths.get(ideDirectory.path))
    }

    @Test
    fun should_not_find_a_basedir_without_ide_directory_nor_content_root() {
        Assertions.assertThrows(ConfigScopeNotFoundException::class.java) { client.resolveBaseDir(project, null) { emptyArray() } }
    }

    @Test
    fun should_not_find_unknown_config_scope_basedir() {
        Assertions.assertThrows(ConfigScopeNotFoundException::class.java) { client.getBaseDir("unknownId") }
    }

    @Test
    fun it_should_send_invalid_token_notification() {
        globalSettings.serverConnections = listOf(ServerConnection.newBuilder().setName("connectionId").build())
        client.invalidToken("connectionId")

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "",
                "The token used for connection 'connectionId' is invalid, please update your credentials"
            )
        )
    }

    @Test
    fun it_should_include_generate_token_action_in_invalid_token_notification() {
        val connection = ServerConnection.newBuilder().setName("connectionId").setHostUrl("https://sonarcloud.io").build()
        globalSettings.serverConnections = listOf(connection)
        
        client.invalidToken("connectionId")

        assertThat(projectNotifications).hasSize(1)
        val notification = projectNotifications[0]
        assertThat(notification.actions).hasSize(2)
        assertThat(notification.actions[0]).isInstanceOf(GenerateTokenAction::class.java)
        assertThat(notification.actions[1]).isInstanceOf(OpenProjectSettingsAction::class.java)
    }

    @Test
    fun should_handle_dependency_risks_changes() {
        val toolWindow = mock(SonarLintToolWindow::class.java)
        replaceProjectService(SonarLintToolWindow::class.java, toolWindow)
        val risksCache = mock(DependencyRisksCache::class.java)
        replaceProjectService(DependencyRisksCache::class.java, risksCache)

        val closedRiskId1 = UUID.randomUUID()
        val closedRiskId2 = UUID.randomUUID()
        val closedRiskIds = setOf(closedRiskId1, closedRiskId2)

        val addedRiskId1 = UUID.randomUUID()
        val addedRiskId2 = UUID.randomUUID()
        val addedRisk1 = aDependencyRiskDto(DependencyRiskDto.Status.OPEN, listOf(), DependencyRiskDto.Severity.HIGH, addedRiskId1)
        val addedRisk2 = aDependencyRiskDto(DependencyRiskDto.Status.OPEN, listOf(), DependencyRiskDto.Severity.HIGH, addedRiskId2)
        val addedRisks = listOf(addedRisk1, addedRisk2)

        val updatedRiskId1 = UUID.randomUUID()
        val updatedRisk1 = aDependencyRiskDto(DependencyRiskDto.Status.SAFE, listOf(), DependencyRiskDto.Severity.HIGH, updatedRiskId1)
        val updatedRisks = listOf(updatedRisk1)

        client.didChangeDependencyRisks(projectBackendId, closedRiskIds, addedRisks, updatedRisks)

        verify(risksCache).update(
            eq(closedRiskIds),
            argThat { addedLocal ->
                addedLocal.size == 2 &&
                addedLocal[0].getId() == addedRiskId1 && !addedLocal[0].isResolved() &&
                addedLocal[1].getId() == addedRiskId2 && !addedLocal[1].isResolved()
            },
            argThat { updatedLocal ->
                updatedLocal.size == 1 &&
                updatedLocal[0].getId() == updatedRiskId1 && updatedLocal[0].isResolved()
            }
        )
        verify(toolWindow).refreshViews()
    }

    @Test
    fun should_not_handle_dependency_risks_changes_for_unknown_project() {
        val closedRiskIds = setOf(UUID.randomUUID())
        val addedRisks = listOf(aDependencyRiskDto(DependencyRiskDto.Status.OPEN, listOf()))
        val updatedRisks = emptyList<DependencyRiskDto>()

        assertDoesNotThrow { client.didChangeDependencyRisks("unknown-project-id", closedRiskIds, addedRisks, updatedRisks) }
    }

    @Test
    fun should_ignore_dependency_risks_changes_of_a_module_scope() {
        val risksCache = mock(DependencyRisksCache::class.java)
        replaceProjectService(DependencyRisksCache::class.java, risksCache)

        client.didChangeDependencyRisks(BackendService.moduleId(module), emptySet(), listOf(aDependencyRiskDto(DependencyRiskDto.Status.OPEN, listOf())), emptyList())

        verifyNoInteractions(risksCache)
    }

    @Test
    fun should_handle_empty_dependency_risks_changes() {
        val toolWindow = mock(SonarLintToolWindow::class.java)
        replaceProjectService(SonarLintToolWindow::class.java, toolWindow)
        val risksCache = mock(DependencyRisksCache::class.java)
        replaceProjectService(DependencyRisksCache::class.java, risksCache)

        client.didChangeDependencyRisks(projectBackendId, emptySet(), emptyList(), emptyList())

        verify(risksCache).update(emptySet(), emptyList(), emptyList())
        verify(toolWindow).refreshViews()
    }

    @Test
    fun should_return_file_exclusions_for_module() {
        setProjectLevelExclusions(listOf("DIRECTORY:wwwroot", "FILE:test.js"))
        globalSettings.fileExclusions = listOf("GLOB:**/*.min.js")

        val exclusions = client.getFileExclusions(BackendService.moduleId(module))

        assertThat(exclusions).contains("**/wwwroot/**")
        assertThat(exclusions).contains("**/test.js")
        assertThat(exclusions).contains("GLOB:**/*.min.js")
    }

    @Test
    fun should_return_file_exclusions_for_project() {
        setProjectLevelExclusions(listOf("DIRECTORY:build", "FILE:generated.java"))
        globalSettings.fileExclusions = listOf("GLOB:**/target/**")

        val exclusions = client.getFileExclusions(projectBackendId)

        assertThat(exclusions).contains("**/build/**")
        assertThat(exclusions).contains("**/generated.java")
        assertThat(exclusions).contains("GLOB:**/target/**")
    }

    @Test
    fun should_return_only_global_exclusions_when_no_project_exclusions() {
        setProjectLevelExclusions(emptyList())
        globalSettings.fileExclusions = listOf("GLOB:**/*.log")

        val exclusions = client.getFileExclusions(BackendService.moduleId(module))

        assertThat(exclusions).containsOnly("GLOB:**/*.log")
    }

    @Test
    fun should_normalize_directory_exclusion_patterns() {
        setProjectLevelExclusions(listOf("DIRECTORY:wwwroot"))

        val exclusions = client.getFileExclusions(BackendService.moduleId(module))

        assertThat(exclusions).contains("**/wwwroot/**")
        assertThat(exclusions).doesNotContain("DIRECTORY:wwwroot")
    }

    @Test
    fun should_normalize_file_exclusion_patterns() {
        setProjectLevelExclusions(listOf("FILE:wwwroot/app.js"))

        val exclusions = client.getFileExclusions(BackendService.moduleId(module))

        assertThat(exclusions).contains("**/wwwroot/app.js")
        assertThat(exclusions).doesNotContain("FILE:wwwroot/app.js")
    }

    @Test
    fun should_handle_windows_paths_in_exclusions() {
        setProjectLevelExclusions(listOf("DIRECTORY:wwwroot\\dist", "FILE:src\\main\\test.js"))

        val exclusions = client.getFileExclusions(BackendService.moduleId(module))

        assertThat(exclusions).anyMatch { it.contains("wwwroot/dist") && !it.contains("\\") }
        assertThat(exclusions).anyMatch { it.contains("src/main/test.js") && !it.contains("\\") }
    }

    @Test
    fun should_show_message_request_with_no_actions() {
        val response = client.showMessageRequest(MessageType.INFO, "Test message", emptyList())

        assertThat(response).isNotNull
        assertThat(response.selectedKey).isNull()
        assertThat(projectNotifications.first().content).isEqualTo("Test message")
    }

    @Test
    fun should_show_message_request_with_actions() {
        val action1 = MessageActionItem("key1", "Action 1", false)
        val action2 = MessageActionItem("key2", "Action 2", true)

        // Run in background as showMessageRequest blocks waiting for user response
        val future = CompletableFuture.runAsync {
            client.showMessageRequest(
                MessageType.INFO,
                "Please choose an option",
                listOf(action1, action2)
            )
        }

        // Wait for notification to be displayed
        await().atMost(5, TimeUnit.SECONDS).untilAsserted {
            assertThat(projectNotifications).hasSize(1)
        }

        assertThat(projectNotifications).extracting("content").containsExactly("Please choose an option")
        assertThat(projectNotifications.first().actions).hasSize(2)

        // Expire notification to unblock the future
        projectNotifications.first().expire()

        // Wait for the background task to complete
        future.get(5, TimeUnit.SECONDS)
    }

    /**
     * Light tests share the global settings, so an earlier test may have enabled or dismissed the suggested languages.
     */
    private fun startWithoutLanguageSuggestions() {
        globalSettings.dismissedLanguageSuggestions = emptyList()
        globalSettings.isEnabledLanguagesCustomized = false
        globalSettings.enabledLanguageNames = emptyList()
    }

    private fun performNotificationAction(notification: Notification, actionText: String) {
        val action = notification.actions.single { it.templatePresentation.text == actionText } as NotificationAction
        ApplicationManager.getApplication().invokeAndWait {
            action.actionPerformed(SonarLintTestUtils.createAnActionEvent(project), notification)
        }
    }

}
