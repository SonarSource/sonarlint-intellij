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

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.openapi.application.impl.NonBlockingReadActionImpl
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileSystem
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.replaceService
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.UIUtil
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.tuple
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.reset
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.refEq
import org.mockito.kotlin.timeout
import org.sonarlint.intellij.AbstractSonarLintHeavyTests
import org.sonarlint.intellij.actions.SonarLintToolWindow
import org.sonarlint.intellij.config.global.ServerConnection
import org.sonarlint.intellij.config.global.credentials.eraseToken
import org.sonarlint.intellij.config.global.credentials.eraseUsernamePassword
import org.sonarlint.intellij.config.global.credentials.setToken
import org.sonarlint.intellij.finding.issue.vulnerabilities.TaintVulnerabilitiesCache
import org.sonarlint.intellij.finding.issue.vulnerabilities.TaintVulnerabilityMatcher
import org.sonarlint.intellij.messages.CredentialsChangeListener
import org.sonarlint.intellij.messages.GlobalConfigurationListener
import org.sonarsource.sonarlint.core.client.utils.IssueResolutionStatus
import org.sonarsource.sonarlint.core.rpc.client.Sloop
import org.sonarsource.sonarlint.core.rpc.client.SloopLauncher
import org.sonarsource.sonarlint.core.rpc.protocol.SonarLintRpcServer
import org.sonarsource.sonarlint.core.rpc.protocol.backend.binding.BindingRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiAgent
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiAgentDetectionSource
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiAgentRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiIntegrationAgentCapability
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiIntegrationConnection
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiIntegrationHost
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiIntegrationScope
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AuthenticateCliWithConnectionParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AuthenticateCliWithConnectionResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AuthenticateCliWithConnectionResponse.Status
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.CliAuthenticationStatus
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.CliInstallationStatus
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.GetAiIntegrationStateParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.GetAiIntegrationStateResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.PrepareAuthenticateCliCommandParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.PrepareCliCommandResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.PrepareIntegrateCliCommandParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationInspectionParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationInspectionResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationState
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationUpdateParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationUpdatePlanResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.SonarQubeCliState
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.UninstallCliResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.binding.GetSharedConnectedModeConfigFileParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.branch.DidVcsRepositoryChangeParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.branch.SonarProjectBranchRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.ConfigurationRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.binding.BindingSuggestionOrigin
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.binding.DidUpdateBindingParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.scope.DidAddConfigurationScopesParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.scope.DidRemoveConfigurationScopeParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.ConnectionRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.GetMCPServerConfigurationParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.GetMCPServerConfigurationResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.auth.HelpGenerateUserTokenParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.config.DidChangeCredentialsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.config.DidUpdateConnectionsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.org.GetOrganizationParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.org.ListUserOrganizationsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.projects.FuzzySearchProjectsResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.file.DidOpenFileParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.file.FileRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.ChangeHotspotStatusParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.CheckLocalDetectionSupportedParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.CheckStatusChangePermittedParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.HotspotRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.HotspotStatus
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.OpenHotspotInBrowserParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.InitializeParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.log.LogLevel
import org.sonarsource.sonarlint.core.rpc.protocol.backend.log.LogRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.log.SetLogLevelParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.RetryDownloadParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.AddIssueCommentParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.ChangeIssueStatusParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.GetEffectiveIssueDetailsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.IssueRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.ReopenIssueParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.ResolutionStatus
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.GetEffectiveRuleDetailsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.RulesRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.telemetry.TelemetryRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.tracking.ListAllResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.tracking.ListAllParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.tracking.TaintVulnerabilityDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.tracking.TaintVulnerabilityTrackingRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.tracking.TextRangeWithHashDto
import org.sonarsource.sonarlint.core.rpc.protocol.client.telemetry.AcceptedBindingSuggestionParams
import org.sonarsource.sonarlint.core.rpc.protocol.common.Either
import org.sonarsource.sonarlint.core.rpc.protocol.common.IssueSeverity
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language
import org.sonarsource.sonarlint.core.rpc.protocol.common.RuleType
import org.sonarsource.sonarlint.core.rpc.protocol.common.SonarCloudRegion
import org.sonarsource.sonarlint.core.rpc.protocol.common.StandardModeDetails

private const val CONNECTION_NAME = "id"

class BackendServiceTests : AbstractSonarLintHeavyTests() {

    private lateinit var sloop: Sloop
    private lateinit var backend: SonarLintRpcServer
    private lateinit var backendConnectionService: ConnectionRpcService
    private lateinit var backendConfigurationService: ConfigurationRpcService
    private lateinit var backendRuleService: RulesRpcService
    private lateinit var backendIssueService: IssueRpcService
    private lateinit var backendBindingService: BindingRpcService
    private lateinit var backendHotspotService: HotspotRpcService
    private lateinit var backendBranchService: SonarProjectBranchRpcService
    private lateinit var backendFileService: FileRpcService
    private lateinit var backendTelemetryService: TelemetryRpcService
    private lateinit var backendAiAgentService: AiAgentRpcService
    private lateinit var taintService: TaintVulnerabilityTrackingRpcService
    private lateinit var backendPluginService: PluginRpcService
    private lateinit var backendLogService: LogRpcService
    private lateinit var toolWindow: SonarLintToolWindow
    private lateinit var service: BackendService
    private var previousTelemetryDisabledValue: String = System.getProperty("sonarlint.telemetry.disabled")
    private var previousMonitoringDisabledValue: String = System.getProperty("sonarlint.monitoring.disabled")

    override fun initApplication() {
        super.initApplication()

        globalSettings.serverConnections = listOf(
            ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("url").build(),
            ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("https://sonarcloud.io").setOrganizationKey("org")
                .build()
        )

        backend = mock(SonarLintRpcServer::class.java)
        `when`(backend.initialize(any())).thenReturn(CompletableFuture.completedFuture(null))
        `when`(backend.shutdown()).thenReturn(CompletableFuture.completedFuture(null))
        backendConnectionService = mock(ConnectionRpcService::class.java)
        backendConfigurationService = mock(ConfigurationRpcService::class.java)
        backendRuleService = mock(RulesRpcService::class.java)
        backendIssueService = mock(IssueRpcService::class.java)
        backendBindingService = mock(BindingRpcService::class.java)
        backendHotspotService = mock(HotspotRpcService::class.java)
        backendBranchService = mock(SonarProjectBranchRpcService::class.java)
        backendFileService = mock(FileRpcService::class.java)
        backendTelemetryService = mock(TelemetryRpcService::class.java)
        backendAiAgentService = mock(AiAgentRpcService::class.java)
        taintService = mock(TaintVulnerabilityTrackingRpcService::class.java)
        backendLogService = mock(LogRpcService::class.java)
        backendPluginService = mock(PluginRpcService::class.java)
        `when`(taintService.listAll(any())).thenReturn(CompletableFuture.completedFuture(ListAllResponse(emptyList())))
        `when`(backend.fileService).thenReturn(backendFileService)
        `when`(backend.connectionService).thenReturn(backendConnectionService)
        `when`(backend.configurationService).thenReturn(backendConfigurationService)
        `when`(backend.rulesService).thenReturn(backendRuleService)
        `when`(backend.issueService).thenReturn(backendIssueService)
        `when`(backend.bindingService).thenReturn(backendBindingService)
        `when`(backend.hotspotService).thenReturn(backendHotspotService)
        `when`(backend.sonarProjectBranchService).thenReturn(backendBranchService)
        `when`(backend.telemetryService).thenReturn(backendTelemetryService)
        `when`(backend.aiAgentService).thenReturn(backendAiAgentService)
        `when`(backend.taintVulnerabilityTrackingService).thenReturn(taintService)
        `when`(backend.logService).thenReturn(backendLogService)
        `when`(backend.pluginService).thenReturn(backendPluginService)
        sloop = mock(Sloop::class.java)
        `when`(sloop.rpcServer).thenReturn(backend)
        `when`(sloop.onExit()).thenReturn(CompletableFuture.completedFuture(null))
        // Return false so that restartBackendService() actually restarts
        `when`(sloop.isAlive).thenReturn(false)
        val sloopLauncher = mock(SloopLauncher::class.java)
        `when`(sloopLauncher.start(any(), any(), any())).thenReturn(sloop)
        service = BackendService(sloopLauncher)
        // modulesAdded() is triggered when the test project is opened during super.initApplication(), before replaceService() is called
    }

    @BeforeEach
    fun resetMockBackend() {
        toolWindow = mock(SonarLintToolWindow::class.java)
        replaceProjectService(SonarLintToolWindow::class.java, toolWindow)
        val refreshed = CountDownLatch(1)
        doAnswer { refreshed.countDown(); null }.`when`(toolWindow).refreshViews()
        service.projectOpened(project)
        service.modulesAdded(project, listOf(module))

        verify(backend, timeout(2000)).initialize(any())
        PlatformTestUtil.waitWithEventsDispatching("Initial taint refresh", { refreshed.count == 0L }, 5000)
        clearInvocations(taintService, toolWindow)

        // Ignore previous events caused by HeavyTestFramework opening a project
        reset(backendConfigurationService)

        previousTelemetryDisabledValue = System.getProperty("sonarlint.telemetry.disabled")
        previousMonitoringDisabledValue = System.getProperty("sonarlint.monitoring.disabled")
    }

    @AfterEach
    override fun tearDown() {
        PasswordSafe.instance.eraseToken(CONNECTION_NAME)
        PasswordSafe.instance.eraseUsernamePassword(CONNECTION_NAME)

        System.setProperty("sonarlint.telemetry.disabled", previousTelemetryDisabledValue)
        System.setProperty("sonarlint.monitoring.disabled", previousMonitoringDisabledValue)
    }

    @Test
    fun test_refresh_taint_matches_under_read_access_then_publishes_and_clears_on_edt() {
        val file = createChildData(orCreateProjectBaseDir, "taint.txt")
        setFileText(file, "vulnerable")
        val cache = project.getService(TaintVulnerabilitiesCache::class.java)
        val response = prepareTaintRefresh(project)
        val publishedIds = mutableListOf<List<UUID>>()
        doAnswer {
            assertThat(ApplicationManager.getApplication().isDispatchThread).isTrue()
            publishedIds.add(cache.taintVulnerabilities.map { it.getId() })
            null
        }.`when`(toolWindow).refreshViews()
        val taint = taintVulnerability()

        response.complete(ListAllResponse(listOf(taint)))
        finishTaintRefresh()

        assertThat(publishedIds).containsExactly(listOf(taint.id))
        assertThat(cache.taintVulnerabilities.single().file()).isEqualTo(file)
        assertThat(cache.taintVulnerabilities.single().rangeMarker()!!.startOffset).isZero()
        verify(taintService).listAll(refEq(ListAllParams(projectBackendId(project), true)))

        prepareTaintRefresh(project).complete(ListAllResponse(emptyList()))
        finishTaintRefresh()
        assertThat(publishedIds).containsExactly(listOf(taint.id), emptyList())
        assertThat(cache.taintVulnerabilities).isEmpty()
    }

    @Test
    fun test_refresh_taint_does_not_block_common_pool_when_background_response_arrives_under_edt_write_lock() {
        val response = prepareTaintRefresh(project)
        val completing = CountDownLatch(1)
        var responseCompletion: CompletableFuture<Void>? = null
        var quiescence: Future<Boolean>? = null
        try {
            ApplicationManager.getApplication().runWriteAction {
                responseCompletion = CompletableFuture.runAsync {
                    completing.countDown()
                    response.complete(ListAllResponse(emptyList()))
                }
                assertThat(completing.await(5, TimeUnit.SECONDS)).isTrue()
                quiescence = AppExecutorUtil.getAppExecutorService().submit<Boolean> {
                    ForkJoinPool.commonPool().awaitQuiescence(1, TimeUnit.SECONDS)
                }
                assertThat(quiescence!!.get(2, TimeUnit.SECONDS)).isTrue()
            }
        } finally {
            // Release the EDT write lock before joining, even when submission blocks.
            responseCompletion?.get(5, TimeUnit.SECONDS)
            quiescence?.get(5, TimeUnit.SECONDS)
            finishTaintRefresh()
        }
        verify(toolWindow).refreshViews()
    }

    @Test
    fun test_refresh_taint_skips_disposed_project_and_response_after_disposal() {
        val closingProject = newTaintProject()
        val cache = closingProject.getService(TaintVulnerabilitiesCache::class.java)
        val response = prepareTaintRefresh(closingProject)
        disposeTaintProject(closingProject)

        response.complete(ListAllResponse(listOf(taintVulnerability())))
        finishTaintRefresh()
        service.refreshTaintVulnerabilities(closingProject)
        finishTaintRefresh()

        verify(taintService, times(1)).listAll(any())
        verify(toolWindow, never()).refreshViews()
        assertThat(cache.taintVulnerabilities).isEmpty()
    }

    @Test
    fun test_refresh_taint_expires_when_project_is_disposed_while_read_is_queued() {
        val closingProject = newTaintProject()
        val cache = closingProject.getService(TaintVulnerabilitiesCache::class.java)
        val response = prepareTaintRefresh(closingProject)
        try {
            ApplicationManager.getApplication().runWriteAction {
                response.complete(ListAllResponse(listOf(taintVulnerability())))
                Disposer.dispose(closingProject)
            }
            finishTaintRefresh()
            assertThat(cache.taintVulnerabilities).isEmpty()
            verify(toolWindow, never()).refreshViews()
        } finally {
            if (!closingProject.isDisposed) disposeTaintProject(closingProject)
        }
    }

    @Test
    fun test_refresh_taint_preserves_cached_findings_when_rpc_fails() {
        val cache = project.getService(TaintVulnerabilitiesCache::class.java)
        val existing = listOf(TaintVulnerabilityMatcher(project).match(taintVulnerability()))
        cache.taintVulnerabilities = existing

        prepareTaintRefresh(project).completeExceptionally(IllegalStateException("RPC failed"))
        finishTaintRefresh()

        assertThat(cache.taintVulnerabilities).isSameAs(existing)
        verify(toolWindow, never()).refreshViews()
    }

    @Test
    fun test_refresh_taint_retries_snapshot_invalidated_by_incremental_updates_during_modality() {
        val cache = project.getService(TaintVulnerabilitiesCache::class.java)
        val matcher = TaintVulnerabilityMatcher(project)
        val removed = taintVulnerability("removed")
        val outdated = taintVulnerability("updated")
        val updated = taintVulnerability("updated")
        val added = taintVulnerability("added")
        val unaffected = taintVulnerability("unaffected")
        cache.taintVulnerabilities = listOf(removed, outdated).map(matcher::match)
        val response = prepareTaintRefresh(project)
        val fresh = CompletableFuture<ListAllResponse>()
        `when`(taintService.listAll(any())).thenReturn(fresh)
        val latest = ListAllResponse(listOf(added, updated, unaffected))
        val matched = CountDownLatch(1)
        val snapshot = listOf(removed, outdated, unaffected)
        val modal = Any()
        try {
            LaterInvocator.enterModal(modal)
            try {
                AppExecutorUtil.getAppExecutorService().submit {
                    response.complete(ListAllResponse(object : List<TaintVulnerabilityDto> by snapshot {
                        override fun iterator() = sequence {
                            yieldAll(snapshot)
                            matched.countDown()
                        }.iterator()
                    }))
                }.get(5, TimeUnit.SECONDS)
                assertThat(matched.await(5, TimeUnit.SECONDS)).isTrue()
                UIUtil.dispatchAllInvocationEvents()
                verify(toolWindow, never()).refreshViews()
                cache.update(setOf(removed.id), listOf(matcher.match(added)), listOf(matcher.match(updated)))
            } finally {
                LaterInvocator.leaveModal(modal)
            }
            finishTaintRefresh()
            assertThat(cache.taintVulnerabilities.map { it.getId() }).containsExactly(added.id, updated.id)
            await().atMost(Duration.ofSeconds(2)).until { fresh.numberOfDependents > 0 }
            verify(taintService, times(2)).listAll(any())
            verify(toolWindow, never()).refreshViews()

            fresh.complete(latest)
            finishTaintRefresh()
            assertThat(cache.taintVulnerabilities.map { it.getId() }).containsExactly(added.id, updated.id, unaffected.id)
            verify(toolWindow).refreshViews()
        } finally {
            fresh.complete(latest)
            finishTaintRefresh()
        }
    }

    @Test
    fun test_refresh_taint_retries_older_snapshot_after_newer_refresh_publishes() {
        val cache = project.getService(TaintVulnerabilitiesCache::class.java)
        val older = prepareTaintRefresh(project)
        val newer = prepareTaintRefresh(project)
        val retry = CompletableFuture<ListAllResponse>()
        `when`(taintService.listAll(any())).thenReturn(retry)
        val current = ListAllResponse(listOf(taintVulnerability("current")))
        try {
            newer.complete(current)
            finishTaintRefresh()
            older.complete(ListAllResponse(listOf(taintVulnerability("stale"))))
            finishTaintRefresh()

            assertThat(cache.taintVulnerabilities.map { it.key() }).containsExactly("current")
            await().atMost(Duration.ofSeconds(2)).until { retry.numberOfDependents > 0 }
            verify(taintService, times(3)).listAll(any())
            verify(toolWindow).refreshViews()

            retry.complete(current)
            finishTaintRefresh()
            assertThat(cache.taintVulnerabilities.map { it.key() }).containsExactly("current")
            verify(toolWindow, times(2)).refreshViews()
        } finally {
            retry.complete(current)
            finishTaintRefresh()
        }
    }

    private fun prepareTaintRefresh(target: Project): CompletableFuture<ListAllResponse> {
        val response = CompletableFuture<ListAllResponse>()
        `when`(taintService.listAll(any())).thenReturn(response)
        service.refreshTaintVulnerabilities(target)
        await().atMost(Duration.ofSeconds(2)).until { response.numberOfDependents > 0 }
        return response
    }

    private fun finishTaintRefresh() {
        assertThat(ForkJoinPool.commonPool().awaitQuiescence(5, TimeUnit.SECONDS)).isTrue()
        NonBlockingReadActionImpl.waitForAsyncTaskCompletion()
        UIUtil.dispatchAllInvocationEvents()
    }

    private fun newTaintProject(): Project = ProjectManagerEx.getInstanceEx()
        .newProject(createTempDirectory().toPath(), OpenProjectTask.build().asNewProject())!!.also {
            it.replaceService(SonarLintToolWindow::class.java, toolWindow, it)
        }

    private fun disposeTaintProject(target: Project) {
        ApplicationManager.getApplication().runWriteAction { Disposer.dispose(target) }
    }

    private fun taintVulnerability(key: String = "taint") = TaintVulnerabilityDto(
        UUID.randomUUID(), key, false, null, "rule", "message", Path.of("taint.txt"), Instant.EPOCH,
        Either.forLeft(StandardModeDetails(IssueSeverity.MAJOR, RuleType.VULNERABILITY)), emptyList(),
        TextRangeWithHashDto(1, 0, 1, 5, "hash"), null, true, false
    )

    @Test
    fun test_initialize_with_existing_connections_when_starting() {
        val paramsCaptor = argumentCaptor<InitializeParams>()
        verify(backend, timeout(500)).initialize(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.sonarQubeConnections).extracting("connectionId", "serverUrl")
            .containsExactly(tuple(CONNECTION_NAME, "url"))
        assertThat(paramsCaptor.firstValue.sonarCloudConnections).extracting("connectionId", "organization")
            .containsExactly(tuple(CONNECTION_NAME, "org"))
    }

    @Test
    fun test_initialize_log_level_matches_verbose_mode() {
        val paramsCaptor = argumentCaptor<InitializeParams>()
        verify(backend, timeout(500)).initialize(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.logLevel).isEqualTo(LogLevel.INFO)

        projectSettings.isVerboseEnabled = true
        clearInvocations(backend)
        service.restartBackendService()
        verify(backend, timeout(2000)).initialize(paramsCaptor.capture())
        assertThat(paramsCaptor.secondValue.logLevel).isEqualTo(LogLevel.DEBUG)
    }

    @Test
    fun test_sync_backend_log_level_when_verbose_enabled() {
        verify(backendLogService, timeout(2000).atLeastOnce()).setLogLevel(any())
        clearInvocations(backendLogService)

        projectSettings.isVerboseEnabled = true
        service.syncBackendLogLevel()
        val logLevelCaptor = argumentCaptor<SetLogLevelParams>()
        verify(backendLogService, timeout(2000)).setLogLevel(logLevelCaptor.capture())
        assertThat(logLevelCaptor.firstValue.newLevel).isEqualTo(LogLevel.DEBUG)
    }

    @Test
    fun test_compute_log_level_from_tracked_projects() {
        projectSettings.isVerboseEnabled = false
        assertThat(BackendService.computeLogLevel(listOf(project))).isEqualTo(LogLevel.INFO)

        projectSettings.isVerboseEnabled = true
        assertThat(BackendService.computeLogLevel(listOf(project))).isEqualTo(LogLevel.DEBUG)
        assertThat(BackendService.computeLogLevel(emptyList())).isEqualTo(LogLevel.INFO)
    }

    @Test
    fun test_initialize_params_focus_and_auto_analysis() {
        verify(backend, timeout(2000)).initialize(any())
        clearInvocations(backend)
        globalSettings.isFocusOnNewCode = true
        globalSettings.isAutoTrigger = false
        service.restartBackendService()
        val paramsCaptor = argumentCaptor<InitializeParams>()

        verify(backend, timeout(2000)).initialize(paramsCaptor.capture())

        val params = paramsCaptor.firstValue
        assertThat(params.isFocusOnNewCode).isTrue()
        assertThat(params.isAutomaticAnalysisEnabled).isFalse()
    }

    @Test
    fun test_initialize_params_http_configuration() {
        try {
            verify(backend, timeout(2000)).initialize(any())
            clearInvocations(backend)
            System.setProperty("sonarlint.ssl.trustStorePath", "/tmp/truststore")
            System.setProperty("sonarlint.ssl.trustStorePassword", "trustpass")
            System.setProperty("sonarlint.ssl.trustStoreType", "JKS")
            System.setProperty("sonarlint.ssl.keyStorePath", "/tmp/keystore")
            System.setProperty("sonarlint.ssl.keyStorePassword", "keypass")
            System.setProperty("sonarlint.ssl.keyStoreType", "PKCS12")
            System.setProperty("sonarlint.http.connectTimeout", "5")
            System.setProperty("sonarlint.http.socketTimeout", "PT10S")
            System.setProperty("sonarlint.http.connectionRequestTimeout", "PT15S")
            System.setProperty("sonarlint.http.responseTimeout", "PT20S")
            service.restartBackendService()
            val paramsCaptor = argumentCaptor<InitializeParams>()
            verify(backend, timeout(2000)).initialize(paramsCaptor.capture())
            val httpConfig = paramsCaptor.firstValue.httpConfiguration
            val trustStorePath = httpConfig.sslConfiguration.trustStorePath?.toString()?.replace('\\', '/')
            val keyStorePath = httpConfig.sslConfiguration.keyStorePath?.toString()?.replace('\\', '/')
            assertThat(trustStorePath).endsWith("/tmp/truststore")
            assertThat(httpConfig.sslConfiguration.trustStorePassword).isEqualTo("trustpass")
            assertThat(httpConfig.sslConfiguration.trustStoreType).isEqualTo("JKS")
            assertThat(keyStorePath).endsWith("/tmp/keystore")
            assertThat(httpConfig.sslConfiguration.keyStorePassword).isEqualTo("keypass")
            assertThat(httpConfig.sslConfiguration.keyStoreType).isEqualTo("PKCS12")
            assertThat(httpConfig.connectTimeout).isEqualTo(Duration.ofMinutes(5))
            assertThat(httpConfig.socketTimeout).isEqualTo(Duration.parse("PT10S"))
            assertThat(httpConfig.connectionRequestTimeout).isEqualTo(Duration.parse("PT15S"))
            assertThat(httpConfig.responseTimeout).isEqualTo(Duration.parse("PT20S"))
        } finally {
            System.clearProperty("sonarlint.ssl.trustStorePath")
            System.clearProperty("sonarlint.ssl.trustStorePassword")
            System.clearProperty("sonarlint.ssl.trustStoreType")
            System.clearProperty("sonarlint.ssl.keyStorePath")
            System.clearProperty("sonarlint.ssl.keyStorePassword")
            System.clearProperty("sonarlint.ssl.keyStoreType")
            System.clearProperty("sonarlint.http.connectTimeout")
            System.clearProperty("sonarlint.http.socketTimeout")
            System.clearProperty("sonarlint.http.connectionRequestTimeout")
            System.clearProperty("sonarlint.http.responseTimeout")
        }
    }

    @Test
    fun test_initialize_params_backend_capabilities() {
        clearInvocations(backend)
        System.setProperty("sonarlint.telemetry.disabled", "true")
        System.setProperty("sonarlint.monitoring.disabled", "true")
        service.restartBackendService()
        val paramsCaptor = argumentCaptor<InitializeParams>()

        verify(backend, timeout(2000)).initialize(paramsCaptor.capture())

        val params = paramsCaptor.firstValue
        assertThat(params.backendCapabilities).doesNotContain(
            org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.BackendCapability.TELEMETRY,
            org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.BackendCapability.MONITORING
        )
    }

    @Test
    fun test_get_ai_integration_state_uses_global_intellij_scope_and_maps_statuses() {
        `when`(backendAiAgentService.getIntegrationState(any())).thenReturn(
            CompletableFuture.completedFuture(
                GetAiIntegrationStateResponse(
                    SonarQubeCliState(CliInstallationStatus.INSTALLED, CliAuthenticationStatus.UNVERIFIED, null, "1.2.3", null, null),
                    listOf(
                        AiIntegrationAgentCapability(AiAgent.GITHUB_COPILOT, listOf(AiAgentDetectionSource.IDE), true, false),
                        AiIntegrationAgentCapability(AiAgent.JUNIE, listOf(AiAgentDetectionSource.IDE), false, true),
                        AiIntegrationAgentCapability(AiAgent.JETBRAINS_AI_ASSISTANT, listOf(AiAgentDetectionSource.IDE), false, true)
                    ),
                    listOf(AiIntegrationConnection("connection", "https://sonar.example", null)),
                    "connection"
                )
            )
        )

        val detectedAgents = listOf(AiAgent.GITHUB_COPILOT, AiAgent.JUNIE, AiAgent.JETBRAINS_AI_ASSISTANT)
        val snapshot = service.getAiIntegrationState(project, detectedAgents).get(2, TimeUnit.SECONDS)

        val captor = argumentCaptor<GetAiIntegrationStateParams>()
        verify(backendAiAgentService).getIntegrationState(captor.capture())
        assertThat(captor.firstValue.ideHost).isEqualTo(AiIntegrationHost.INTELLIJ)
        assertThat(captor.firstValue.scope).isEqualTo(AiIntegrationScope.GLOBAL)
        assertThat(captor.firstValue.configurationScopeId).isEqualTo(BackendService.projectId(project))
        assertThat(captor.firstValue.detectedAgents).containsExactlyElementsOf(detectedAgents)
        assertThat(captor.firstValue.isDiscoverLocalAgentClis).isTrue()
        assertThat(snapshot.cli.installation).isEqualTo(CliInstallationStatus.INSTALLED)
        assertThat(snapshot.cli.authentication).isEqualTo(CliAuthenticationStatus.UNVERIFIED)
        assertThat(snapshot.cli.version).isEqualTo("1.2.3")
        assertThat(snapshot.agents.map { it.agent }).containsExactlyElementsOf(detectedAgents)
        assertThat(snapshot.agents).allSatisfy {
            assertThat(it.detectionSources).containsExactly(AiAgentDetectionSource.IDE)
        }
        assertThat(snapshot.agents.first().cliIntegrationSupported).isTrue()
        assertThat(snapshot.agents.first().standaloneMcpSupported).isFalse()
        assertThat(snapshot.agents.drop(1)).allSatisfy {
            assertThat(it.cliIntegrationSupported).isFalse()
            assertThat(it.standaloneMcpSupported).isTrue()
        }
        assertThat(snapshot.connectionChoices.single().connectionId).isEqualTo("connection")
        assertThat(snapshot.connectionChoices.single().serverUrl).isEqualTo("https://sonar.example")
        assertThat(snapshot.connectionChoices.single().organization).isNull()
        assertThat(snapshot.recommendedConnectionId).isEqualTo("connection")
    }

    @Test
    fun test_saved_token_authentication_forwards_connection_id_and_all_responses() {
        Status.entries.forEach { status ->
            val response = AuthenticateCliWithConnectionResponse(status, "diagnostic")
            `when`(backendAiAgentService.authenticateCliWithConnection(any())).thenReturn(CompletableFuture.completedFuture(response))

            assertThat(service.authenticateCliWithConnection("connection").get(2, TimeUnit.SECONDS)).isSameAs(response)
        }
        val captor = argumentCaptor<AuthenticateCliWithConnectionParams>()
        verify(backendAiAgentService, times(4)).authenticateCliWithConnection(captor.capture())
        assertThat(captor.allValues.map { it.connectionId }).containsOnly("connection")
    }

    @Test
    fun test_saved_token_authentication_cancellation_reaches_the_rpc_future() {
        val rpcFuture = CompletableFuture<AuthenticateCliWithConnectionResponse>()
        `when`(backendAiAgentService.authenticateCliWithConnection(any())).thenReturn(rpcFuture)

        val request = service.authenticateCliWithConnection("connection")
        verify(backendAiAgentService, timeout(2000)).authenticateCliWithConnection(any())
        request.cancel(true)

        await().atMost(Duration.ofSeconds(2)).untilAsserted { assertThat(rpcFuture).isCancelled() }
    }

    @Test
    fun test_saved_token_authentication_cancellation_during_rpc_dispatch() {
        val dispatchStarted = CountDownLatch(1)
        val releaseDispatch = CountDownLatch(1)
        val rpcFuture = CompletableFuture<AuthenticateCliWithConnectionResponse>()
        `when`(backendAiAgentService.authenticateCliWithConnection(any())).thenAnswer {
            dispatchStarted.countDown()
            releaseDispatch.await(2, TimeUnit.SECONDS)
            rpcFuture
        }

        val request = service.authenticateCliWithConnection("connection")
        assertThat(dispatchStarted.await(2, TimeUnit.SECONDS)).isTrue()
        request.cancel(true)
        releaseDispatch.countDown()

        await().atMost(Duration.ofSeconds(2)).untilAsserted { assertThat(rpcFuture).isCancelled() }
    }

    @Test
    fun test_discover_ai_agents_at_startup_without_an_open_project() {
        `when`(backendAiAgentService.getIntegrationState(any())).thenReturn(
            CompletableFuture.completedFuture(
                GetAiIntegrationStateResponse(
                    SonarQubeCliState(CliInstallationStatus.NOT_INSTALLED, CliAuthenticationStatus.UNKNOWN, null, null, null, null),
                    emptyList(), emptyList(), null
                )
            )
        )

        service.getAiIntegrationState(null, listOf(AiAgent.GITHUB_COPILOT)).get(2, TimeUnit.SECONDS)

        val captor = argumentCaptor<GetAiIntegrationStateParams>()
        verify(backendAiAgentService).getIntegrationState(captor.capture())
        assertThat(captor.firstValue.configurationScopeId).isNull()
        assertThat(captor.firstValue.scope).isEqualTo(AiIntegrationScope.GLOBAL)
        assertThat(captor.firstValue.detectedAgents).containsExactly(AiAgent.GITHUB_COPILOT)
        assertThat(captor.firstValue.isDiscoverLocalAgentClis).isTrue()
    }

    @Test
    fun test_prepare_cli_commands_keep_arguments_structured_and_authentication_uses_connection_id_only() {
        val response = PrepareCliCommandResponse("sonar", listOf("auth", "--connection", "connection"))
        `when`(backendAiAgentService.prepareInstallCommand()).thenReturn(CompletableFuture.completedFuture(response))
        `when`(backendAiAgentService.prepareAuthenticateCommand(any())).thenReturn(CompletableFuture.completedFuture(response))
        `when`(backendAiAgentService.prepareIntegrateCommand(any())).thenReturn(CompletableFuture.completedFuture(response))

        assertThat(service.prepareInstallCliCommand().get().arguments).containsExactly("auth", "--connection", "connection")
        service.prepareAuthenticateCliCommand("connection").get()
        service.prepareIntegrateCliCommand(AiAgent.CURSOR).get()

        val authCaptor = argumentCaptor<PrepareAuthenticateCliCommandParams>()
        verify(backendAiAgentService).prepareAuthenticateCommand(authCaptor.capture())
        assertThat(authCaptor.firstValue.connectionId).isEqualTo("connection")
        assertThat(authCaptor.firstValue.serverUrl).isNull()
        assertThat(authCaptor.firstValue.organization).isNull()
        val integrateCaptor = argumentCaptor<PrepareIntegrateCliCommandParams>()
        verify(backendAiAgentService).prepareIntegrateCommand(integrateCaptor.capture())
        assertThat(integrateCaptor.firstValue.agent).isEqualTo(AiAgent.CURSOR)
    }

    @Test
    fun test_uninstall_cli_returns_the_backend_response() {
        val uninstallResponse = UninstallCliResponse(UninstallCliResponse.Status.UNINSTALLED, "reset warning", "cleanup warning", null)
        `when`(backendAiAgentService.uninstallCli()).thenReturn(CompletableFuture.completedFuture(uninstallResponse))

        val result = service.uninstallCli().get(2, TimeUnit.SECONDS)

        assertThat(result.status).isEqualTo(UninstallCliResponse.Status.UNINSTALLED)
        assertThat(result.stdout).isEqualTo("reset warning")
        assertThat(result.stderr).isEqualTo("cleanup warning")
        verify(backendAiAgentService).uninstallCli()
    }

    @Test
    fun test_mcp_wrappers_map_all_calls_and_send_only_token_credentials() {
        `when`(backendAiAgentService.inspectMcpConfiguration(any())).thenReturn(
            CompletableFuture.completedFuture(McpConfigurationInspectionResponse(McpConfigurationState.MALFORMED, listOf("bad json")))
        )
        `when`(backendAiAgentService.planMcpConfigurationUpdate(any())).thenReturn(
            CompletableFuture.completedFuture(McpConfigurationUpdatePlanResponse(McpConfigurationState.STANDALONE, "updated", listOf("planner diagnostic")))
        )
        `when`(backendConnectionService.getMCPServerConfiguration(any())).thenReturn(
            CompletableFuture.completedFuture(GetMCPServerConfigurationResponse("generated"))
        )

        assertThat(service.inspectMcpConfiguration(AiAgent.CLAUDE_CODE, "content").get().state.name).isEqualTo("MALFORMED")
        val plan = service.planMcpConfigurationUpdate(AiAgent.CLAUDE_CODE, "content", "generated").get()
        assertThat(plan.updatedContent).isEqualTo("updated")
        assertThat(plan.diagnostics).containsExactly("planner diagnostic")
        assertThat(service.generateMcpConfiguration("connection", "token-value").get())
            .isEqualTo("generated")

        val inspectCaptor = argumentCaptor<McpConfigurationInspectionParams>()
        verify(backendAiAgentService).inspectMcpConfiguration(inspectCaptor.capture())
        assertThat(inspectCaptor.firstValue.agent).isEqualTo(AiAgent.CLAUDE_CODE)
        assertThat(inspectCaptor.firstValue.content).isEqualTo("content")
        val planCaptor = argumentCaptor<McpConfigurationUpdateParams>()
        verify(backendAiAgentService).planMcpConfigurationUpdate(planCaptor.capture())
        assertThat(planCaptor.firstValue.sonarMcpConfiguration).isEqualTo("generated")
        val generationCaptor = argumentCaptor<GetMCPServerConfigurationParams>()
        verify(backendConnectionService).getMCPServerConfiguration(generationCaptor.capture())
        assertThat(generationCaptor.firstValue.connectionId).isEqualTo("connection")
        assertThat(generationCaptor.firstValue.token).isEqualTo("token-value")
    }

    @Test
    fun test_notify_backend_when_adding_a_sonarqube_connection() {
        service.connectionsUpdated(listOf(ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("url").build()))

        val paramsCaptor = argumentCaptor<DidUpdateConnectionsParams>()
        verify(backendConnectionService, timeout(500)).didUpdateConnections(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.sonarQubeConnections).extracting("connectionId", "serverUrl")
            .containsExactly(tuple(CONNECTION_NAME, "url"))
    }

    @Test
    fun test_notify_backend_when_adding_a_sonarcloud_connection() {
        service.connectionsUpdated(listOf(ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("https://sonarcloud.io").setOrganizationKey("org")
            .build()))

        val paramsCaptor = argumentCaptor<DidUpdateConnectionsParams>()
        verify(backendConnectionService, timeout(500)).didUpdateConnections(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.sonarCloudConnections).extracting("connectionId", "organization")
            .containsExactly(tuple(CONNECTION_NAME, "org"))
    }

    @Test
    fun test_current_connection_snapshot_tracks_unapplied_drafts() {
        val draft = ServerConnection.newBuilder().setName("draft").setHostUrl("url").build()
        val publisher = ApplicationManager.getApplication().messageBus.syncPublisher(GlobalConfigurationListener.TOPIC)

        publisher.draftChanged(listOf(draft))
        assertThat(service.getCurrentConnection("draft")).isSameAs(draft)

        publisher.changed(globalSettings.serverConnections)
        assertThat(service.getCurrentConnection("draft")).isNull()
    }

    @Test
    fun test_connection_change_listener_accepts_incomplete_cloud_draft() {
        clearInvocations(backendConnectionService)
        val draft = ServerConnection.newBuilder().setName("draft").setHostUrl("https://sonarcloud.io").build()

        ApplicationManager.getApplication().messageBus
            .syncPublisher(GlobalConfigurationListener.TOPIC).draftChanged(listOf(draft))

        val paramsCaptor = argumentCaptor<DidUpdateConnectionsParams>()
        verify(backendConnectionService, timeout(2000)).didUpdateConnections(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.sonarCloudConnections).isEmpty()
    }

    @Test
    fun test_dispatches_connection_update_before_search_and_releases_chain_after_search_invocation() {
        clearInvocations(backendConnectionService)
        val updateStarted = CountDownLatch(1)
        val releaseUpdate = CountDownLatch(1)
        doAnswer {
            updateStarted.countDown()
            releaseUpdate.await(5, TimeUnit.SECONDS)
            null
        }.`when`(backendConnectionService).didUpdateConnections(any())
        val response = mock(FuzzySearchProjectsResponse::class.java)
        val responseFuture = CompletableFuture<FuzzySearchProjectsResponse>()
        `when`(backendConnectionService.fuzzySearchProjects(any())).thenReturn(responseFuture)
        val connection = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("url").build()

        service.connectionsUpdated(listOf(connection))
        assertThat(updateStarted.await(2, TimeUnit.SECONDS)).isTrue()
        val searchFuture = service.fuzzySearchProjects(connection, "project")
        verify(backendConnectionService, never()).fuzzySearchProjects(any())

        releaseUpdate.countDown()
        verify(backendConnectionService, timeout(2000)).fuzzySearchProjects(any())
        service.connectionsUpdated(listOf(connection))
        verify(backendConnectionService, timeout(2000).times(2)).didUpdateConnections(any())
        assertThat(searchFuture).isNotDone()

        responseFuture.complete(response)
        assertThat(searchFuture.join()).isSameAs(response)
    }

    @Test
    fun test_propagates_connection_dispatch_failure_to_search_and_recovers_on_later_update() {
        clearInvocations(backendConnectionService)
        doThrow(IllegalStateException("dispatch failed"))
            .doNothing()
            .`when`(backendConnectionService).didUpdateConnections(any())
        val response = mock(FuzzySearchProjectsResponse::class.java)
        `when`(backendConnectionService.fuzzySearchProjects(any()))
            .thenReturn(CompletableFuture.completedFuture(response))
        val connection = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("url").build()

        service.connectionsUpdated(listOf(connection))
        val failedSearch = service.fuzzySearchProjects(connection, "project")

        assertThatThrownBy { failedSearch.join() }
            .hasRootCauseInstanceOf(IllegalStateException::class.java)
            .hasRootCauseMessage("dispatch failed")
        verify(backendConnectionService, never()).fuzzySearchProjects(any())

        service.connectionsUpdated(listOf(connection))
        assertThat(service.fuzzySearchProjects(connection, "project").join()).isSameAs(response)
        verify(backendConnectionService, times(1)).fuzzySearchProjects(any())
    }

    @Test
    fun test_restart_initializes_backend_with_unapplied_connections() {
        verify(backend, timeout(2000)).initialize(any())
        clearInvocations(backend)
        val edited = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("new-url").build()
        val draft = ServerConnection.newBuilder().setName("draft").setHostUrl("draft-url").build()
        ApplicationManager.getApplication().messageBus
            .syncPublisher(GlobalConfigurationListener.TOPIC).draftChanged(listOf(edited, draft))

        service.restartBackendService()

        val paramsCaptor = argumentCaptor<InitializeParams>()
        verify(backend, timeout(2000)).initialize(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.sonarQubeConnections).extracting("connectionId", "serverUrl")
            .containsExactly(tuple(CONNECTION_NAME, "new-url"), tuple("draft", "draft-url"))
        assertThat(paramsCaptor.firstValue.sonarCloudConnections).isEmpty()
        assertThat(service.getCurrentConnection("draft")).isSameAs(draft)
    }

    @Test
    fun test_hold_credentials_change_after_restart_when_draft_removed_the_connection() {
        verify(backend, timeout(2000)).initialize(any())
        clearInvocations(backend, backendConnectionService)
        val publisher = ApplicationManager.getApplication().messageBus.syncPublisher(GlobalConfigurationListener.TOPIC)
        publisher.draftChanged(emptyList())

        service.restartBackendService()
        verify(backend, timeout(2000)).initialize(any())
        ApplicationManager.getApplication().messageBus.syncPublisher(CredentialsChangeListener.TOPIC).onCredentialsChanged(CONNECTION_NAME)
        Thread.sleep(300)
        verify(backendConnectionService, never()).didChangeCredentials(any())

        publisher.draftChanged(listOf(ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("https://replacement").build()))

        verify(backendConnectionService, timeout(2000)).didChangeCredentials(refEq(DidChangeCredentialsParams(CONNECTION_NAME)))
    }

    @Test
    fun test_restart_does_not_restore_applied_connections_removed_from_draft() {
        verify(backend, timeout(2000)).initialize(any())
        clearInvocations(backend)
        ApplicationManager.getApplication().messageBus
            .syncPublisher(GlobalConfigurationListener.TOPIC).draftChanged(emptyList())

        service.restartBackendService()

        val paramsCaptor = argumentCaptor<InitializeParams>()
        verify(backend, timeout(2000)).initialize(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.sonarQubeConnections).isEmpty()
        assertThat(paramsCaptor.firstValue.sonarCloudConnections).isEmpty()
    }

    @Test
    fun test_discarding_connection_drafts_restores_saved_connections_and_restart_reads_latest_settings() {
        clearInvocations(backendConnectionService)
        val savedServer = ServerConnection.newBuilder().setName("server").setHostUrl("url").build()
        val savedCloud = ServerConnection.newBuilder().setName("cloud").setHostUrl("https://sonarcloud.io").setOrganizationKey("org").build()
        globalSettings.serverConnections = listOf(savedServer, savedCloud)
        val edited = ServerConnection.newBuilder().setName("server").setHostUrl("discarded-url").build()
        val draft = ServerConnection.newBuilder().setName("draft").setHostUrl("draft-url").build()
        ApplicationManager.getApplication().messageBus
            .syncPublisher(GlobalConfigurationListener.TOPIC).draftChanged(listOf(edited, draft))

        service.discardConnectionDrafts()

        assertThat(service.getCurrentConnection("draft")).isNull()
        assertThat(service.getCurrentConnection("server")).isNull()
        val updateCaptor = argumentCaptor<DidUpdateConnectionsParams>()
        verify(backendConnectionService, timeout(2000).times(2)).didUpdateConnections(updateCaptor.capture())
        val restoredConnections = updateCaptor.allValues.last()
        assertThat(restoredConnections.sonarQubeConnections).extracting("connectionId", "serverUrl")
            .containsExactly(tuple("server", "url"))
        assertThat(restoredConnections.sonarCloudConnections).extracting("connectionId", "organization")
            .containsExactly(tuple("cloud", "org"))

        val latestSavedServer = ServerConnection.newBuilder().setName("server").setHostUrl("updated-url").build()
        globalSettings.serverConnections = listOf(latestSavedServer, savedCloud)
        clearInvocations(backend)
        service.restartBackendService()

        val initializeCaptor = argumentCaptor<InitializeParams>()
        verify(backend, timeout(2000)).initialize(initializeCaptor.capture())
        assertThat(initializeCaptor.firstValue.sonarQubeConnections).extracting("connectionId", "serverUrl")
            .containsExactly(tuple("server", "updated-url"))
        assertThat(initializeCaptor.firstValue.sonarCloudConnections).extracting("connectionId", "organization")
            .containsExactly(tuple("cloud", "org"))
    }

    @Test
    fun test_failed_connection_dispatch_recovers_after_backend_restart() {
        clearInvocations(backendConnectionService)
        doThrow(IllegalStateException("dispatch failed"))
            .`when`(backendConnectionService).didUpdateConnections(any())
        val connection = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("url").build()
        service.connectionsUpdated(listOf(connection))

        assertThatThrownBy { service.fuzzySearchProjects(connection, "before restart").join() }
            .hasRootCauseInstanceOf(IllegalStateException::class.java)

        val response = mock(FuzzySearchProjectsResponse::class.java)
        `when`(backendConnectionService.fuzzySearchProjects(any()))
            .thenReturn(CompletableFuture.completedFuture(response))
        service.restartBackendService()
        verify(backend, timeout(2000).times(2)).initialize(any())

        assertThat(service.fuzzySearchProjects(connection, "after restart").get(5, TimeUnit.SECONDS))
            .isSameAs(response)
    }

    @Test
    fun test_search_invocation_failure_does_not_block_fresh_retry() {
        clearInvocations(backendConnectionService)
        val response = mock(FuzzySearchProjectsResponse::class.java)
        `when`(backendConnectionService.fuzzySearchProjects(any()))
            .thenThrow(IllegalStateException("search dispatch failed"))
            .thenReturn(CompletableFuture.completedFuture(response))
        val connection = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("url").build()

        assertThatThrownBy { service.fuzzySearchProjects(connection, "first").join() }
            .hasRootCauseInstanceOf(IllegalStateException::class.java)
        assertThat(service.fuzzySearchProjects(connection, "retry").join()).isSameAs(response)
        verify(backendConnectionService, times(2)).fuzzySearchProjects(any())
    }

    @Test
    fun test_notify_backend_when_opening_a_non_bound_project() {
        service.projectClosed(project)
        service.modulesAdded(project, listOf())

        val paramsCaptor = argumentCaptor<DidAddConfigurationScopesParams>()
        await().during(500, TimeUnit.MILLISECONDS).untilAsserted {
            verify(backendConfigurationService, timeout(500).atLeastOnce()).didAddConfigurationScopes(paramsCaptor.capture())
        }
        assertThat(paramsCaptor.firstValue.addedScopes).extracting(
            CONNECTION_NAME,
            "name",
            "parentId",
            "bindable",
            "binding.connectionId",
            "binding.sonarProjectKey",
            "binding.bindingSuggestionDisabled"
        ).containsExactly(tuple(projectBackendId(project), project.name, null, true, null, null, false))
    }

    @Test
    fun test_notify_backend_when_opening_a_bound_project() {
        val connection = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("url").build()
        globalSettings.serverConnections = listOf(connection)
        projectSettings.bindTo(connection, "key")

        service.projectClosed(project)
        service.modulesAdded(project, listOf())

        val paramsCaptor = argumentCaptor<DidAddConfigurationScopesParams>()
        verify(backendConfigurationService, timeout(500).atLeastOnce()).didAddConfigurationScopes(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.addedScopes).extracting(
            CONNECTION_NAME,
            "name",
            "parentId",
            "bindable",
            "binding.connectionId",
            "binding.sonarProjectKey",
            "binding.bindingSuggestionDisabled"
        ).containsExactly(tuple(projectBackendId(project), project.name, null, true, CONNECTION_NAME, "key", false))
    }

    @Test
    fun test_notify_backend_when_closing_a_project() {
        val newProject = ProjectManagerEx.getInstanceEx().openProject(Path.of("test"), OpenProjectTask.build().asNewProject())!!
        service.modulesAdded(newProject, listOf())

        ProjectManagerEx.getInstanceEx().closeAndDispose(newProject)

        val paramsCaptor = argumentCaptor<DidRemoveConfigurationScopeParams>()
        verify(backendConfigurationService, timeout(500)).didRemoveConfigurationScope(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.removedId).isEqualTo(projectBackendId(newProject))
    }

    @Test
    fun test_notify_backend_when_binding_a_project() {
        service.projectBound(project, ProjectBinding(CONNECTION_NAME, "key", emptyMap()), BindingSuggestionOrigin.PROJECT_NAME)

        val paramsCaptor = argumentCaptor<DidUpdateBindingParams>()
        verify(backendConfigurationService, timeout(500)).didUpdateBinding(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configScopeId",
            "updatedBinding.connectionId",
            "updatedBinding.sonarProjectKey",
            "updatedBinding.bindingSuggestionDisabled"
        ).containsExactly(projectBackendId(project), CONNECTION_NAME, "key", false)

        val acceptedSuggestionCaptor = argumentCaptor<AcceptedBindingSuggestionParams>()
        verify(backendTelemetryService).acceptedBindingSuggestion(acceptedSuggestionCaptor.capture())
        assertThat(acceptedSuggestionCaptor.firstValue).extracting(AcceptedBindingSuggestionParams::getOrigin)
            .isEqualTo(BindingSuggestionOrigin.PROJECT_NAME)
    }

    @Test
    fun test_notify_backend_when_binding_a_project_manually() {
        service.projectBound(project, ProjectBinding(CONNECTION_NAME, "key", emptyMap()), null)

        val paramsCaptor = argumentCaptor<DidUpdateBindingParams>()
        verify(backendConfigurationService, timeout(500)).didUpdateBinding(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configScopeId",
            "updatedBinding.connectionId",
            "updatedBinding.sonarProjectKey",
            "updatedBinding.bindingSuggestionDisabled"
        ).containsExactly(projectBackendId(project), CONNECTION_NAME, "key", false)
        verify(backendTelemetryService).addedManualBindings()
    }

    @Test
    fun test_notify_backend_when_binding_a_project_with_binding_suggestions_disabled() {
        projectSettings.isBindingSuggestionsEnabled = false
        service.projectBound(project, ProjectBinding(CONNECTION_NAME, "key", emptyMap()), BindingSuggestionOrigin.PROJECT_NAME)

        val paramsCaptor = argumentCaptor<DidUpdateBindingParams>()
        verify(backendConfigurationService, timeout(500)).didUpdateBinding(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configScopeId",
            "updatedBinding.connectionId",
            "updatedBinding.sonarProjectKey",
            "updatedBinding.bindingSuggestionDisabled"
        ).containsExactly(projectBackendId(project), CONNECTION_NAME, "key", true)
    }

    @Test
    fun test_notify_backend_when_binding_a_project_having_module_overrides() {
        projectSettings.isBindingSuggestionsEnabled = false
        val moduleBackendId = moduleBackendId(module)

        service.projectBound(project, ProjectBinding(CONNECTION_NAME, "key", mapOf(Pair(module, "moduleKey"))), BindingSuggestionOrigin.PROJECT_NAME)

        val paramsCaptor = argumentCaptor<DidUpdateBindingParams>()
        verify(backendConfigurationService, timeout(500).times(2)).didUpdateBinding(paramsCaptor.capture())
        assertThat(paramsCaptor.allValues).extracting(
            "configScopeId",
            "updatedBinding.connectionId",
            "updatedBinding.sonarProjectKey",
            "updatedBinding.bindingSuggestionDisabled"
        ).containsExactlyInAnyOrder(
            tuple(projectBackendId(project), CONNECTION_NAME, "key", true),
            tuple(moduleBackendId, CONNECTION_NAME, "moduleKey", true)
        )
    }

    @Test
    fun test_notify_backend_when_closing_a_project_having_module_overrides() {
        projectSettings.isBindingSuggestionsEnabled = false
        val moduleId = moduleBackendId(module)

        service.projectClosed(project)

        val paramsCaptor = argumentCaptor<DidRemoveConfigurationScopeParams>()
        verify(backendConfigurationService, timeout(2_000).times(2)).didRemoveConfigurationScope(paramsCaptor.capture())
        assertThat(paramsCaptor.allValues).extracting(
            "removedId"
        ).containsExactlyInAnyOrder(
            moduleId,
            projectBackendId(project)
        )
    }

    @Test
    fun test_notify_backend_when_unbinding_a_project() {
        service.projectUnbound(project)

        val paramsCaptor = argumentCaptor<DidUpdateBindingParams>()
        verify(backendConfigurationService, timeout(500)).didUpdateBinding(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configScopeId",
            "updatedBinding.connectionId",
            "updatedBinding.sonarProjectKey",
            "updatedBinding.bindingSuggestionDisabled"
        ).containsExactly(projectBackendId(project), null, null, false)
    }

    @Test
    fun test_notify_backend_when_unbinding_a_module() {
        service.moduleUnbound(module)
        val moduleId = moduleBackendId(module)

        val paramsCaptor = argumentCaptor<DidUpdateBindingParams>()
        verify(backendConfigurationService, timeout(500)).didUpdateBinding(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configScopeId",
            "updatedBinding.connectionId",
            "updatedBinding.sonarProjectKey",
            "updatedBinding.bindingSuggestionDisabled"
        ).containsExactly(moduleId, null, null, true)
    }

    @Test
    fun test_notify_backend_when_disabling_binding_suggestions_for_a_project() {
        service.bindingSuggestionsDisabled(project)

        val paramsCaptor = argumentCaptor<DidUpdateBindingParams>()
        verify(backendConfigurationService, timeout(500)).didUpdateBinding(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configScopeId",
            "updatedBinding.connectionId",
            "updatedBinding.sonarProjectKey",
            "updatedBinding.bindingSuggestionDisabled"
        ).containsExactly(projectBackendId(project), null, null, true)
    }

    @Test
    fun test_notify_backend_when_connection_token_changed() {
        ApplicationManager.getApplication().messageBus.syncPublisher(CredentialsChangeListener.TOPIC).onCredentialsChanged(CONNECTION_NAME)

        await().atMost(Duration.ofSeconds(3)).untilAsserted {
            verify(backendConnectionService).didChangeCredentials(refEq(DidChangeCredentialsParams(CONNECTION_NAME)))
        }
    }

    @Test
    fun test_hold_credentials_change_until_connection_replaced_under_same_name_is_added_back() {
        val publisher = ApplicationManager.getApplication().messageBus.syncPublisher(GlobalConfigurationListener.TOPIC)
        val replacement = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("https://replacement").build()
        publisher.draftChanged(listOf(replacement))
        verify(backendConnectionService, timeout(2000)).didUpdateConnections(any())
        clearInvocations(backendConnectionService)

        // removing then re-adding a connection in the settings dialog saves the new token in between
        publisher.draftChanged(emptyList())
        ApplicationManager.getApplication().messageBus.syncPublisher(CredentialsChangeListener.TOPIC).onCredentialsChanged(CONNECTION_NAME)
        verify(backendConnectionService, timeout(2000)).didUpdateConnections(any())
        Thread.sleep(300)
        verify(backendConnectionService, never()).didChangeCredentials(any())

        publisher.draftChanged(listOf(replacement))

        val order = inOrder(backendConnectionService)
        order.verify(backendConnectionService, timeout(2000).times(2)).didUpdateConnections(any())
        order.verify(backendConnectionService, timeout(2000)).didChangeCredentials(refEq(DidChangeCredentialsParams(CONNECTION_NAME)))
    }

    @Test
    fun test_drop_held_credentials_change_when_connection_is_not_added_back() {
        val publisher = ApplicationManager.getApplication().messageBus.syncPublisher(GlobalConfigurationListener.TOPIC)
        val connection = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("https://replacement").build()
        publisher.draftChanged(listOf(connection))
        verify(backendConnectionService, timeout(2000)).didUpdateConnections(any())
        clearInvocations(backendConnectionService)
        publisher.draftChanged(emptyList())
        ApplicationManager.getApplication().messageBus.syncPublisher(CredentialsChangeListener.TOPIC).onCredentialsChanged(CONNECTION_NAME)
        publisher.changed(emptyList())
        publisher.draftChanged(listOf(connection))

        verify(backendConnectionService, timeout(2000).times(3)).didUpdateConnections(any())
        Thread.sleep(300)
        verify(backendConnectionService, never()).didChangeCredentials(any())
    }

    @Test
    fun test_shut_backend_down_when_disposing_service() {
        service.dispose()

        verify(backend, timeout(500)).shutdown()
    }

    @Test
    fun test_get_effective_rule_details() {
        val ruleKey = "key"

        service.getEffectiveRuleDetails(module, ruleKey, null)

        val paramsCaptor = argumentCaptor<GetEffectiveRuleDetailsParams>()
        verify(backendRuleService, timeout(500)).getEffectiveRuleDetails(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configurationScopeId",
            "ruleKey"
        ).containsExactly(moduleBackendId(module), ruleKey)
    }

    @Test
    fun test_get_effective_issue_details() {
        val issueId = UUID.randomUUID()

        service.getEffectiveIssueDetails(module, issueId)

        val paramsCaptor = argumentCaptor<GetEffectiveIssueDetailsParams>()
        verify(backendIssueService, timeout(500)).getEffectiveIssueDetails(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configurationScopeId",
            "issueId"
        ).containsExactly(moduleBackendId(module), issueId)
    }

    @Test
    fun test_get_shared_connected_mode_config() {
        service.getSharedConnectedModeConfigFileContents(project)

        val paramsCaptor = argumentCaptor<GetSharedConnectedModeConfigFileParams>()
        verify(backendBindingService, timeout(500)).getSharedConnectedModeConfigFileContents(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.configScopeId).isEqualTo(projectBackendId(project))
    }

    @Test
    fun test_help_generate_user_token() {
        val serverUrl = "http://localhost:1234"

        service.helpGenerateUserToken(serverUrl)

        val paramsCaptor = argumentCaptor<HelpGenerateUserTokenParams>()
        verify(backendConnectionService, timeout(500)).helpGenerateUserToken(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "serverUrl",
            "utm.medium",
            "utm.source",
            "utm.content",
            "utm.term",
        ).containsExactly(
            serverUrl,
            "referral",
            "sq-ide-product-intellij",
            "create-new-connection-panel",
            "create-sqc-token"
        )
    }

    @Test
    fun test_open_hotspot_in_browser() {
        val hotspotKey = "key"

        service.openHotspotInBrowser(module, hotspotKey)

        val paramsCaptor = argumentCaptor<OpenHotspotInBrowserParams>()
        verify(backendHotspotService, timeout(500)).openHotspotInBrowser(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configScopeId",
            "hotspotKey"
        ).containsExactly(moduleBackendId(module), hotspotKey)
    }

    @Test
    fun test_check_local_detection_for_hotspot() {
        service.checkLocalSecurityHotspotDetectionSupported(project)

        val paramsCaptor = argumentCaptor<CheckLocalDetectionSupportedParams>()
        verify(backendHotspotService, timeout(500)).checkLocalDetectionSupported(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.configScopeId).isEqualTo(projectBackendId(project))
    }

    @Test
    fun test_change_status_for_hotspot() {
        val hotspotKey = "key"
        val newStatus = HotspotStatus.FIXED

        service.changeStatusForHotspot(module, hotspotKey, newStatus)

        val paramsCaptor = argumentCaptor<ChangeHotspotStatusParams>()
        verify(backendHotspotService, timeout(500)).changeStatus(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configurationScopeId",
            "hotspotKey",
            "newStatus"
        ).containsExactly(moduleBackendId(module), hotspotKey, newStatus)
    }

    @Test
    fun test_mark_as_resolved() {
        val issueKey = "key"
        val newStatus = IssueResolutionStatus.ACCEPT
        val isTaint = false

        service.markAsResolved(module, issueKey, newStatus, isTaint)

        val paramsCaptor = argumentCaptor<ChangeIssueStatusParams>()
        verify(backendIssueService, timeout(500)).changeStatus(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configurationScopeId",
            "issueKey",
            "newStatus",
            "isTaintIssue"
        ).containsExactly(moduleBackendId(module), issueKey, ResolutionStatus.valueOf(newStatus.name), isTaint)
    }

    @Test
    fun test_reopen_issue() {
        val issueId = CONNECTION_NAME
        val isTaint = false

        service.reopenIssue(module, issueId, isTaint)

        val paramsCaptor = argumentCaptor<ReopenIssueParams>()
        verify(backendIssueService, timeout(500)).reopenIssue(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configurationScopeId",
            "issueId",
            "isTaintIssue"
        ).containsExactly(moduleBackendId(module), issueId, isTaint)
    }

    @Test
    fun test_comment_issue() {
        val issueKey = "key"
        val comment = "comment"

        service.addCommentOnIssue(module, issueKey, comment)

        val paramsCaptor = argumentCaptor<AddIssueCommentParams>()
        verify(backendIssueService, timeout(500)).addComment(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "configurationScopeId",
            "issueKey",
            "text"
        ).containsExactly(moduleBackendId(module), issueKey, comment)
    }

    @Test
    fun test_hotspot_change_permitted() {
        val connectionId = CONNECTION_NAME
        val hotspotKey = "key"

        service.checkStatusChangePermitted(connectionId, hotspotKey)

        val paramsCaptor = argumentCaptor<CheckStatusChangePermittedParams>()
        verify(backendHotspotService, timeout(500)).checkStatusChangePermitted(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "connectionId",
            "hotspotKey"
        ).containsExactly(connectionId, hotspotKey)
    }

    @Test
    fun test_issue_change_permitted() {
        val connectionId = CONNECTION_NAME
        val issueKey = "key"

        service.checkIssueStatusChangePermitted(connectionId, issueKey)

        val paramsCaptor = argumentCaptor<org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.CheckStatusChangePermittedParams>()
        verify(backendIssueService, timeout(500)).checkStatusChangePermitted(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).extracting(
            "connectionId",
            "issueKey"
        ).containsExactly(connectionId, issueKey)
    }

    @Test
    fun test_did_vcs_repo_change() {
        service.didVcsRepoChange(project)

        val paramsCaptor = argumentCaptor<DidVcsRepositoryChangeParams>()
        verify(backendBranchService, timeout(500)).didVcsRepositoryChange(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.configurationScopeId).isEqualTo(projectBackendId(project))
    }

    @Test
    fun test_check_list_user_organizations_for_sonarqube() {
        PasswordSafe.instance.setToken(CONNECTION_NAME, "token")
        val serverConnection = ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("url").build()

        service.listUserOrganizations(serverConnection)

        val paramsCaptor = argumentCaptor<ListUserOrganizationsParams>()
        verify(backendConnectionService, timeout(500)).listUserOrganizations(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.region).isEqualTo(SonarCloudRegion.EU)
        assertThat(paramsCaptor.firstValue.credentials.isLeft).isTrue()
        assertThat(paramsCaptor.firstValue.credentials.left.token).isEqualTo("token")
    }

    @Test
    fun test_initialize_params_sonarcloud_au_alternative_environment() {
        try {
            verify(backend, timeout(2000)).initialize(any())
            clearInvocations(backend)
            System.setProperty("sonarlint.internal.sonarcloud.au.url", "https://au-sc-staging.io")
            System.setProperty("sonarlint.internal.sonarcloud.au.api.url", "https://api.au-sc-staging.io")
            System.setProperty("sonarlint.internal.sonarcloud.au.websocket.url", "wss://events-api.au-sc-staging.io")
            service.restartBackendService()
            val paramsCaptor = argumentCaptor<InitializeParams>()
            verify(backend, timeout(2000)).initialize(paramsCaptor.capture())

            val regions = paramsCaptor.firstValue.alternativeSonarCloudEnvironment!!.alternateRegionUris
            assertThat(regions.keys).containsExactly(SonarCloudRegion.AU)
            val au = regions[SonarCloudRegion.AU]!!
            assertThat(au.uri.toString()).isEqualTo("https://au-sc-staging.io")
            assertThat(au.apiUri.toString()).isEqualTo("https://api.au-sc-staging.io")
            assertThat(au.webSocketsEndpointUri.toString()).isEqualTo("wss://events-api.au-sc-staging.io")
        } finally {
            System.clearProperty("sonarlint.internal.sonarcloud.au.url")
            System.clearProperty("sonarlint.internal.sonarcloud.au.api.url")
            System.clearProperty("sonarlint.internal.sonarcloud.au.websocket.url")
        }
    }

    @Test
    fun test_check_list_user_organizations_for_sonarcloud_au() {
        PasswordSafe.instance.setToken(CONNECTION_NAME, "token")
        val serverConnection = ServerConnection.newBuilder()
            .setName(CONNECTION_NAME)
            .setRegion(SonarCloudRegion.AU.name)
            .setHostUrl("https://sonarqube.au")
            .setOrganizationKey("org")
            .build()

        service.listUserOrganizations(serverConnection)

        val paramsCaptor = argumentCaptor<ListUserOrganizationsParams>()
        verify(backendConnectionService, timeout(500)).listUserOrganizations(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.region).isEqualTo(SonarCloudRegion.AU)
    }

    @Test
    fun test_check_list_user_organizations_for_sonarcloud() {
        PasswordSafe.instance.setToken(CONNECTION_NAME, "token")
        val serverConnection = ServerConnection.newBuilder()
            .setName(CONNECTION_NAME)
            .setRegion(SonarCloudRegion.US.name)
            .setHostUrl("https://sonarcloud.us")
            .setOrganizationKey("org")
            .build()

        service.listUserOrganizations(serverConnection)

        val paramsCaptor = argumentCaptor<ListUserOrganizationsParams>()
        verify(backendConnectionService, timeout(500)).listUserOrganizations(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.region).isEqualTo(SonarCloudRegion.US)
        assertThat(paramsCaptor.firstValue.credentials.isLeft).isTrue()
        assertThat(paramsCaptor.firstValue.credentials.left.token).isEqualTo("token")
    }

    @Test
    fun test_get_organization() {
        PasswordSafe.instance.setToken(CONNECTION_NAME, "token")
        val serverConnection =
            ServerConnection.newBuilder().setName(CONNECTION_NAME).setHostUrl("https://sonarcloud.io").setOrganizationKey("org").build()
        val organizationKey = "org"

        service.getOrganization(serverConnection, organizationKey)

        val paramsCaptor = argumentCaptor<GetOrganizationParams>()
        verify(backendConnectionService, timeout(500)).getOrganization(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue.organizationKey).isEqualTo(organizationKey)
        assertThat(paramsCaptor.firstValue.credentials.isLeft).isTrue()
        assertThat(paramsCaptor.firstValue.credentials.left.token).isEqualTo("token")
    }

    @Test
    fun test_did_open_file_for_project() {
        val file = mock<VirtualFile>()
        val fileSystem = mock<VirtualFileSystem>()

        `when`(fileSystem.protocol).thenReturn("file")
        `when`(file.fileSystem).thenReturn(fileSystem)
        `when`(file.path).thenReturn("/test.java")
        `when`(file.isInLocalFileSystem).thenReturn(true)

        service.didOpenFile(project, file)

        val paramsCaptor = argumentCaptor<DidOpenFileParams>()
        verify(backendFileService, timeout(500)).didOpenFile(paramsCaptor.capture())

        assertThat(paramsCaptor.firstValue.configurationScopeId).isEqualTo(projectBackendId(project))
        assertThat(paramsCaptor.firstValue.fileUri.toString()).startsWith("file:/")
        assertThat(paramsCaptor.firstValue.fileUri.path).endsWith("/test.java")
    }

    @Test
    fun test_did_open_file_for_module() {
        val file = mock<VirtualFile>()
        val fileSystem = mock<VirtualFileSystem>()

        `when`(fileSystem.protocol).thenReturn("file")
        `when`(file.fileSystem).thenReturn(fileSystem)
        `when`(file.path).thenReturn("/test.java")
        `when`(file.isInLocalFileSystem).thenReturn(true)

        service.didOpenFile(module, file)

        val paramsCaptor = argumentCaptor<DidOpenFileParams>()
        verify(backendFileService, timeout(500)).didOpenFile(paramsCaptor.capture())

        assertThat(paramsCaptor.firstValue.configurationScopeId).isEqualTo(moduleBackendId(module))
        assertThat(paramsCaptor.firstValue.fileUri.scheme).isEqualTo("file")
        assertThat(paramsCaptor.firstValue.fileUri.path).endsWith("/test.java")
    }

    @Test
    fun test_retry_standalone_download() {
        val request = service.retryStandaloneDownload(Language.CPP)

        val paramsCaptor = argumentCaptor<RetryDownloadParams>()
        verify(backendPluginService, timeout(500)).retryDownload(paramsCaptor.capture())
        assertThat(paramsCaptor.firstValue).usingRecursiveComparison().isEqualTo(RetryDownloadParams(null, Language.CPP))
        request.get(5, java.util.concurrent.TimeUnit.SECONDS)
    }

    @Test
    fun test_retry_standalone_download_fails_when_the_request_cannot_be_sent() {
        doThrow(IllegalStateException("backend down")).`when`(backendPluginService).retryDownload(any())

        val request = service.retryStandaloneDownload(Language.CPP)

        assertThatThrownBy { request.get(5, java.util.concurrent.TimeUnit.SECONDS) }.hasCauseInstanceOf(IllegalStateException::class.java)
    }

}
