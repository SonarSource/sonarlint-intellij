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

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.guessModuleDir
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.PlatformTestUtil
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
import org.sonarlint.intellij.finding.hotspot.HotspotsAvailability
import org.sonarlint.intellij.finding.sca.DependencyRisksCache
import org.sonarlint.intellij.finding.sca.aDependencyRiskDto
import org.sonarlint.intellij.messages.PLUGIN_STATUS_CHANGE_TOPIC
import org.sonarlint.intellij.messages.PluginStatusChangeListener
import org.sonarlint.intellij.notifications.DontShowAgainAction
import org.sonarlint.intellij.notifications.GenerateTokenAction
import org.sonarlint.intellij.notifications.OpenLinkAction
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
import org.sonarsource.sonarlint.core.rpc.protocol.client.hotspot.HotspotDetailsDto
import org.sonarsource.sonarlint.core.rpc.protocol.client.hotspot.ShowHotspotsMigrationMessageParams
import org.sonarsource.sonarlint.core.rpc.protocol.client.message.MessageActionItem
import org.sonarsource.sonarlint.core.rpc.protocol.client.message.MessageType
import org.sonarsource.sonarlint.core.rpc.protocol.client.plugin.DidSkipLoadingPluginParams
import org.sonarsource.sonarlint.core.rpc.protocol.client.language.LanguageEnablementTrigger
import org.sonarsource.sonarlint.core.rpc.protocol.common.ClientFileDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Either
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language
import org.sonarsource.sonarlint.core.rpc.protocol.common.TextRangeDto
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
    fun should_route_the_language_suggestion_to_the_project_notifications() {
        globalSettings.dismissedLanguageSuggestions = emptyList()

        client.suggestEnablingLanguages(projectBackendId, setOf(Language.PYTHON), LanguageEnablementTrigger.FILE_OPENED)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertThat(projectNotifications).extracting("title", "content").containsExactly(
            tuple(
                "SonarQube for IDE - language detected",
                "We detected the usage of Python. Would you like to enable this language for analysis?"
            )
        )
    }

    @Test
    fun should_ignore_the_language_suggestion_of_an_unknown_project() {
        globalSettings.dismissedLanguageSuggestions = emptyList()

        client.suggestEnablingLanguages("unknown", setOf(Language.PYTHON), LanguageEnablementTrigger.FILE_OPENED)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertThat(projectNotifications).isEmpty()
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

    @Test
    fun should_show_the_hotspots_migration_message_with_a_docs_link_and_a_way_to_dismiss_it() {
        client.showHotspotsMigrationMessage(hotspotsMigrationParams(uniqueHotspotsMigrationId(), projectBackendId))

        val notification = projectNotifications.single()
        assertThat(notification.title).isEmpty()
        assertThat(notification.content).isEqualTo(HOTSPOTS_MIGRATION_TEXT)
        assertThat(notification.type).isEqualTo(NotificationType.WARNING)
        assertThat(notification.actions).hasSize(2)
        assertThat(notification.actions[0]).isInstanceOf(OpenLinkAction::class.java)
        assertThat(notification.actions[0].templatePresentation.text).isEqualTo("Learn more")
        assertThat((notification.actions[0] as OpenLinkAction).link).isEqualTo(HOTSPOTS_MIGRATION_DOCS_URL)
        assertThat(notification.actions[1]).isInstanceOf(DontShowAgainAction::class.java)
    }

    @Test
    fun should_not_show_the_hotspots_migration_message_again_once_dismissed() {
        val doNotShowAgainId = uniqueHotspotsMigrationId()
        try {
            client.showHotspotsMigrationMessage(hotspotsMigrationParams(doNotShowAgainId, projectBackendId))
            val notification = projectNotifications.single()
            notification.actions.filterIsInstance<DontShowAgainAction>().single()
                .actionPerformed(SonarLintTestUtils.createAnActionEvent(project), notification)
            assertThat(PropertiesComponent.getInstance().getBoolean(doNotShowAgainId)).isTrue()
            assertThat(projectNotifications).isEmpty()

            client.showHotspotsMigrationMessage(hotspotsMigrationParams(doNotShowAgainId, projectBackendId))

            assertThat(projectNotifications).isEmpty()
        } finally {
            PropertiesComponent.getInstance().unsetValue(doNotShowAgainId)
        }
    }

    @Test
    fun should_show_the_hotspots_migration_message_for_a_module_scope() {
        client.showHotspotsMigrationMessage(hotspotsMigrationParams(uniqueHotspotsMigrationId(), BackendService.moduleId(module)))

        assertThat(projectNotifications).hasSize(1)
    }

    @Test
    fun should_not_show_the_hotspots_migration_message_for_an_unknown_configuration_scope() {
        client.showHotspotsMigrationMessage(hotspotsMigrationParams(uniqueHotspotsMigrationId(), "unknown-scope"))

        assertThat(projectNotifications).isEmpty()
    }

    @Test
    fun should_keep_the_hotspots_availability_of_a_module_scope_in_its_project() {
        val availability = mock(HotspotsAvailability::class.java)
        replaceProjectService(HotspotsAvailability::class.java, availability)

        client.didChangeHotspotsAvailability(BackendService.moduleId(module), true)

        verify(availability).setAvailable(BackendService.moduleId(module), true)
    }

    @Test
    fun should_not_open_a_hotspot_when_hotspots_are_not_available() {
        val availability = mock(HotspotsAvailability::class.java)
        replaceProjectService(HotspotsAvailability::class.java, availability)
        whenever(availability.isAvailable(projectBackendId)).thenReturn(false)

        client.showHotspot(projectBackendId, hotspotDetails())

        assertThat(projectNotifications).extracting("content")
            .containsExactly("The Security Hotspot could not be opened: Security Hotspots are not available in this project")
    }

    @Test
    fun should_open_a_hotspot_when_hotspots_are_available() {
        val availability = mock(HotspotsAvailability::class.java)
        replaceProjectService(HotspotsAvailability::class.java, availability)
        whenever(availability.isAvailable(projectBackendId)).thenReturn(true)

        client.showHotspot(projectBackendId, hotspotDetails())

        assertThat(projectNotifications).extracting("content")
            .containsExactly("Unable to open finding. Cannot find the file: $MISSING_HOTSPOT_PATH. Please verify you are in the right branch.")
    }

    @Test
    fun should_not_open_a_hotspot_of_a_scope_without_hotspots_when_another_scope_has_them() {
        val availability = HotspotsAvailability(project)
        replaceProjectService(HotspotsAvailability::class.java, availability)
        availability.setAvailable(projectBackendId, true)
        availability.setAvailable(BackendService.moduleId(module), false)

        client.showHotspot(BackendService.moduleId(module), hotspotDetails())

        assertThat(projectNotifications).extracting("content")
            .containsExactly("The Security Hotspot could not be opened: Security Hotspots are not available in this project")
    }

    private fun hotspotDetails() = HotspotDetailsDto(
        "hotspotKey", "message", MISSING_HOTSPOT_PATH, TextRangeDto(1, 0, 1, 1), "author", "TO_REVIEW", null,
        HotspotDetailsDto.HotspotRule("java:S1234", "name", "category", "HIGH", "risk", "vulnerability", "fix"), "code"
    )

    private fun uniqueHotspotsMigrationId() = "sonarlint.hotspots.migration.${UUID.randomUUID()}.id"

    private fun hotspotsMigrationParams(doNotShowAgainId: String, configScopeId: String) =
        ShowHotspotsMigrationMessageParams(doNotShowAgainId, configScopeId, HOTSPOTS_MIGRATION_TEXT, HOTSPOTS_MIGRATION_DOCS_URL)

    companion object {
        private val MISSING_HOTSPOT_PATH = Paths.get("src", "MissingHotspot.java")
        private const val HOTSPOTS_MIGRATION_DOCS_URL = "https://docs.example.org/hotspots-migration"
        private const val HOTSPOTS_MIGRATION_TEXT = "Security hotspots are deprecated. Ask an administrator to run the migration."
    }

}
