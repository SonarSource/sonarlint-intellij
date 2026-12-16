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

import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ApplicationNamesInfo
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ProjectManagerListener
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.serviceContainer.NonInjectable
import com.intellij.util.concurrency.AppExecutorUtil
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Duration
import java.time.format.DateTimeParseException
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Filter
import java.util.logging.Level
import java.util.logging.Logger
import org.apache.commons.io.FileUtils
import org.sonarlint.intellij.SonarLintIntelliJClient
import org.sonarlint.intellij.SonarLintPlugin
import org.sonarlint.intellij.ai.AiIntegrationSnapshot
import org.sonarlint.intellij.ai.CliCommand
import org.sonarlint.intellij.ai.toAiIntegrationSnapshot
import org.sonarlint.intellij.actions.RestartBackendAction.Companion.SONARLINT_ERROR_MSG
import org.sonarlint.intellij.actions.RestartBackendNotificationAction
import org.sonarlint.intellij.actions.SonarLintToolWindow
import org.sonarlint.intellij.analysis.AnalysisSubmitter
import org.sonarlint.intellij.analysis.AnalysisSubmitter.Companion.collectContributedLanguages
import org.sonarlint.intellij.analysis.GlobalBackgroundTaskTracker
import org.sonarlint.intellij.common.ui.ReadActionUtils.Companion.computeReadActionSafely
import org.sonarlint.intellij.common.ui.SonarLintConsole
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.Settings.getGlobalSettings
import org.sonarlint.intellij.config.Settings.getSettingsFor
import org.sonarlint.intellij.config.global.NodeJsSettings
import org.sonarlint.intellij.config.global.ServerConnection
import org.sonarlint.intellij.config.global.SonarLintGlobalSettings
import org.sonarlint.intellij.config.global.credentials.CredentialsService
import org.sonarlint.intellij.finding.hotspot.HotspotsAvailability
import org.sonarlint.intellij.finding.issue.vulnerabilities.TaintVulnerabilitiesCache
import org.sonarlint.intellij.finding.issue.vulnerabilities.TaintVulnerabilityMatcher
import org.sonarlint.intellij.fs.VirtualFileEvent
import org.sonarlint.intellij.messages.CredentialsChangeListener
import org.sonarlint.intellij.messages.GlobalConfigurationListener
import org.sonarlint.intellij.monitoring.MonitoringService
import org.sonarlint.intellij.notifications.SonarLintProjectNotifications.Companion.projectLessNotification
import org.sonarlint.intellij.promotion.UtmParameters
import org.sonarlint.intellij.ui.UiUtils.Companion.runOnUiThread
import org.sonarlint.intellij.util.GlobalLogOutput
import org.sonarlint.intellij.util.SonarLintAppUtils.getRelativePathForAnalysis
import org.sonarlint.intellij.util.VirtualFileUtils.toURI
import org.sonarlint.intellij.util.runOnPooledThread
import org.sonarsource.sonarlint.core.client.utils.ClientLogOutput
import org.sonarsource.sonarlint.core.client.utils.IssueResolutionStatus
import org.sonarsource.sonarlint.core.rpc.client.Sloop
import org.sonarsource.sonarlint.core.rpc.client.SloopLauncher
import org.sonarsource.sonarlint.core.rpc.protocol.SonarLintRpcServer
import org.sonarsource.sonarlint.core.rpc.protocol.backend.analysis.AnalyzeFileListParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.analysis.AnalyzeFullProjectParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.analysis.AnalyzeOpenFilesParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.analysis.AnalyzeVCSChangedFilesParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.analysis.DidChangeAutomaticAnalysisSettingParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.analysis.DidChangeClientNodeJsPathParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.analysis.ForceAnalyzeResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiAgent
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiIntegrationHost
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AiIntegrationScope
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AuthenticateCliWithConnectionParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.AuthenticateCliWithConnectionResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.GetAiIntegrationStateParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.PrepareAuthenticateCliCommandParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.PrepareCliCommandResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.PrepareIntegrateCliCommandParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.UninstallCliResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationInspectionParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationInspectionResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationUpdateParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.ai.McpConfigurationUpdatePlanResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.GetMCPServerConfigurationParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.binding.GetSharedConnectedModeConfigFileParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.binding.GetSharedConnectedModeConfigFileResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.branch.DidVcsRepositoryChangeParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.binding.BindingConfigurationDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.binding.BindingSuggestionOrigin
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.binding.DidUpdateBindingParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.scope.ConfigurationScopeDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.scope.DidAddConfigurationScopesParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.config.scope.DidRemoveConfigurationScopeParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.auth.HelpGenerateUserTokenParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.auth.HelpGenerateUserTokenResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.common.TransientSonarCloudConnectionDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.common.TransientSonarQubeConnectionDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.config.DidChangeCredentialsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.config.DidUpdateConnectionsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.config.SonarCloudConnectionConfigurationDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.config.SonarQubeConnectionConfigurationDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.org.GetOrganizationParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.org.GetOrganizationResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.org.ListUserOrganizationsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.org.ListUserOrganizationsResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.projects.FuzzySearchProjectsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.projects.FuzzySearchProjectsResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.projects.GetAllProjectsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.projects.GetAllProjectsResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.validate.ValidateConnectionParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.connection.validate.ValidateConnectionResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.file.DidCloseFileParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.file.DidOpenFileParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.file.DidUpdateFileSystemParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.file.GetFilesStatusParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.ChangeHotspotStatusParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.CheckLocalDetectionSupportedParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.CheckLocalDetectionSupportedResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.CheckStatusChangePermittedParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.CheckStatusChangePermittedResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.HotspotStatus
import org.sonarsource.sonarlint.core.rpc.protocol.backend.hotspot.OpenHotspotInBrowserParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.BackendCapability
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.CSharpRuntime
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.ClientConstantInfoDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.HttpConfigurationDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.InitializeParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.JsTsRequirementsDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.LanguageSpecificRequirements
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.SonarCloudAlternativeEnvironmentDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.SonarQubeCloudRegionDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.SslConfigurationDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.initialize.TelemetryClientConstantAttributesDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.AddIssueCommentParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.ChangeIssueStatusParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.GetEffectiveIssueDetailsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.GetEffectiveIssueDetailsResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.ReopenIssueParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.ReopenIssueResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.ResolutionStatus
import org.sonarsource.sonarlint.core.rpc.protocol.backend.log.LogLevel
import org.sonarsource.sonarlint.core.rpc.protocol.backend.log.SetLogLevelParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.newcode.GetNewCodeDefinitionParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.GetPluginStatusesParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.GetPluginStatusesResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.RetryDownloadParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.SetStandaloneEnabledLanguagesParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.progress.CancelTaskParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.remediation.aicodefix.SuggestFixParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.remediation.aicodefix.SuggestFixResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.GetEffectiveRuleDetailsParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.GetEffectiveRuleDetailsResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.GetStandaloneRuleDescriptionParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.GetStandaloneRuleDescriptionResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.ListAllStandaloneRulesDefinitionsResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.StandaloneRuleConfigDto
import org.sonarsource.sonarlint.core.rpc.protocol.backend.rules.UpdateStandaloneRulesConfigurationParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.sca.ChangeDependencyRiskStatusParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.sca.CheckDependencyRiskSupportedParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.sca.CheckDependencyRiskSupportedResponse
import org.sonarsource.sonarlint.core.rpc.protocol.backend.sca.DependencyRiskTransition
import org.sonarsource.sonarlint.core.rpc.protocol.backend.sca.OpenDependencyRiskInBrowserParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.telemetry.TelemetryRpcService
import org.sonarsource.sonarlint.core.rpc.protocol.backend.tracking.ListAllParams
import org.sonarsource.sonarlint.core.rpc.protocol.client.telemetry.AcceptedBindingSuggestionParams
import org.sonarsource.sonarlint.core.rpc.protocol.common.ClientFileDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Either
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language
import org.sonarsource.sonarlint.core.rpc.protocol.common.SonarCloudRegion
import org.sonarsource.sonarlint.core.rpc.protocol.common.TokenDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.UsernamePasswordDto
import org.sonarsource.sonarlint.plugin.api.module.file.ModuleFileEvent
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.CheckStatusChangePermittedParams as issueCheckStatusChangePermittedParams
import org.sonarsource.sonarlint.core.rpc.protocol.backend.issue.CheckStatusChangePermittedResponse as issueCheckStatusChangePermittedResponse

@Service(Service.Level.APP)
class BackendService : Disposable {
    private val projectsOpened = mutableSetOf<Project>()
    private var initializationTriedOnce = AtomicBoolean(false)
    private var backendFuture = CompletableFuture<SonarLintRpcServer>()
    private val connectionDispatchLock = Any()
    private val connectionInvocationLock = Any()
    private var connectionDispatchTail: CompletableFuture<Void> = CompletableFuture.completedFuture(null)
    private var currentConnectionsById: Map<String, ServerConnection>? = null
    private var connectionDispatchGeneration = 0L

    // Both guarded by connectionInvocationLock. Names of the connections last sent to the backend (null while unknown) and
    // credential changes received while their connection was absent from the backend.
    private var backendConnectionNames: Set<String>? = null
    private val pendingCredentialChanges = mutableSetOf<String>()
    private var sloop: Sloop? = null
    private var defaultSloopLauncher: SloopLauncher? = null
    private var intentionalRestart = AtomicBoolean(false)

    constructor()

    // for tests only
    @NonInjectable
    constructor(sloopLauncher: SloopLauncher) {
        this.defaultSloopLauncher = sloopLauncher
    }

    init {
        registerListeners()
    }

    private fun registerListeners() {
        val busConnection = ApplicationManager.getApplication().messageBus.connect()
        busConnection.subscribe(GlobalConfigurationListener.TOPIC, object : GlobalConfigurationListener.Adapter() {
            override fun applied(previousSettings: SonarLintGlobalSettings, newSettings: SonarLintGlobalSettings) {
                connectionsUpdated(newSettings.serverConnections)
                val languages = LanguageEnablement.selection(newSettings)
                if (languages != LanguageEnablement.selection(previousSettings)) {
                    setStandaloneEnabledLanguages(languages)
                }
            }

            override fun changed(serverList: List<ServerConnection>) {
                connectionsUpdated(serverList)
            }

            override fun draftChanged(serverList: List<ServerConnection>) {
                updateConnections(serverList, true)
            }
        })
        busConnection.subscribe(ProjectManager.TOPIC, object : ProjectManagerListener {
            override fun projectClosing(project: Project) {
                runOnPooledThread { this@BackendService.projectClosed(project) }
            }
        })
        busConnection.subscribe(CredentialsChangeListener.TOPIC, CredentialsChangeListener { connectionId ->
            dispatchConnectionAction { notifyCredentialsChanged(it, connectionId) }
        })
    }

    private fun <T> requestFromBackend(action: (SonarLintRpcServer) -> CompletableFuture<T>): CompletableFuture<T> {
        return ensureBackendInitialized().thenComposeAsync(action)
    }

    private fun notifyBackend(action: (SonarLintRpcServer) -> Unit) {
        ensureBackendInitialized().thenAcceptAsync(action)
    }

    private fun dispatchConnectionUpdate(serverConnections: List<ServerConnection>, isDraft: Boolean, action: (SonarLintRpcServer) -> Unit) {
        synchronized(connectionDispatchLock) {
            currentConnectionsById = if (isDraft) serverConnections.associateBy { it.name } else null
            dispatchConnectionAction(action)
        }
    }

    private fun dispatchConnectionAction(action: (SonarLintRpcServer) -> Unit) {
        synchronized(connectionDispatchLock) {
            val generation = connectionDispatchGeneration
            connectionDispatchTail = connectionDispatchTail
                .handle<Void> { _, _ -> null }
                .thenCompose { ensureBackendInitialized() }
                .thenAcceptAsync { backend ->
                    synchronized(connectionInvocationLock) {
                        if (generation == connectionDispatchGeneration) {
                            action(backend)
                        }
                    }
                }
        }
    }

    private fun <T> dispatchConnectionRequest(action: (SonarLintRpcServer) -> CompletableFuture<T>): CompletableFuture<T> {
        return synchronized(connectionDispatchLock) {
            val generation = connectionDispatchGeneration
            val initialized = connectionDispatchTail.thenCompose { ensureBackendInitialized() }
            val invocation = initialized.thenApplyAsync { backend ->
                synchronized(connectionInvocationLock) {
                    if (generation != connectionDispatchGeneration) {
                        throw CancellationException("Backend restarted before project search")
                    }
                    action(backend)
                }
            }
            connectionDispatchTail = invocation.handle<Void> { _, error ->
                if (error != null && initialized.isCompletedExceptionally) {
                    throw error
                }
                null
            }
            invocation.thenCompose { it }
        }
    }

    private fun ensureBackendInitialized(): CompletableFuture<SonarLintRpcServer> {
        if (!initializationTriedOnce.getAndSet(true)) {
            if (ApplicationManager.getApplication().isUnitTestMode) {
                // workaround for tests as tasks are executed on UI thread
                runOnPooledThread {
                    ProgressManager.getInstance().run(createServiceStartingTask())
                }
            } else {
                // this will run in a background task
                ProgressManager.getInstance().run(createServiceStartingTask())
            }
        }
        return backendFuture
    }

    private fun createServiceStartingTask(): Task.Backgroundable {
        return object : Task.Backgroundable(null, "Starting SonarQube for IDE service\u2026", false) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    val sloop = startSloopProcess()
                    this@BackendService.sloop = sloop
                    getService(GlobalLogOutput::class.java).log("Migrating the storage...", ClientLogOutput.Level.INFO)
                    migrateStoragePath()
                    getService(GlobalLogOutput::class.java).log(
                        "Listening for SonarQube for IDE service exit...",
                        ClientLogOutput.Level.INFO
                    )
                    listenForProcessExit(sloop)
                    getService(GlobalLogOutput::class.java).log(
                        "Initializing the SonarQube for IDE service...",
                        ClientLogOutput.Level.INFO
                    )
                    initRpcServer(sloop.rpcServer)[1, TimeUnit.MINUTES]
                    getService(GlobalLogOutput::class.java).log("SonarQube for IDE service initialized...", ClientLogOutput.Level.INFO)
                    backendFuture.complete(sloop.rpcServer)
                } catch (_: TimeoutException) {
                    GlobalLogOutput.get().log(
                        "The 'Starting SonarQube for IDE service...' task timed out, please capture thread dumps of the 'SonarLintServerCli' process and report the problem to the SonarQube for IDE maintainers",
                        ClientLogOutput.Level.ERROR
                    )
                    handleSloopExited()
                    backendFuture.cancel(true)
                } catch (t: Throwable) {
                    GlobalLogOutput.get().logError("Cannot start the SonarQube for IDE service", t)
                    handleSloopExited()
                    backendFuture.cancel(true)
                }
            }
        }
    }

    private fun startSloopProcess(): Sloop {
        // SLI-1330
        val lsp4jLogger = Logger.getLogger("org.eclipse.lsp4j.jsonrpc.RemoteEndpoint")
        lsp4jLogger.filter = Filter { logRecord ->
            return@Filter if (logRecord.level == Level.SEVERE) {
                logRecord.level = Level.OFF
                GlobalLogOutput.get().logError(logRecord.message, logRecord.thrown)
                false
            } else true
        }
        getService(GlobalLogOutput::class.java).log("Starting the SonarQube for IDE service process...", ClientLogOutput.Level.INFO)
        MonitoringService.init()
        val sloopLauncher = this.defaultSloopLauncher ?: SloopLauncher(SonarLintIntelliJClient)
        val customJrePath = getPathProperty("sonarlint.jre.path")?.also {
            getService(GlobalLogOutput::class.java).log("Custom JRE detected: $it", ClientLogOutput.Level.INFO)
        }
        val jreHomePath = customJrePath ?: getPathProperty("java.home")
        val sloopPath = getService(SonarLintPlugin::class.java).path.resolve("sloop")
        getService(GlobalLogOutput::class.java).log("Listing SonarQube for IDE service files:", ClientLogOutput.Level.INFO)
        sloopPath.toFile().walkTopDown().forEach { file ->
            getService(GlobalLogOutput::class.java).log(file.absolutePath, ClientLogOutput.Level.INFO)
        }
        return sloopLauncher.start(
            sloopPath,
            jreHomePath,
            "-Xms384m -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -XX:-UseBASE64Intrinsics"
        )
    }

    private fun listenForProcessExit(sloopProcess: Sloop) {
        sloopProcess.onExit().thenAcceptAsync { handleSloopExited() }
    }

    private fun handleSloopExited() {
        ProjectManager.getInstance().openProjects.forEach { project ->
            // A new backend reports again, and what the previous one said does not hold anymore
            getService(project, HotspotsAvailability::class.java).clear()
            runOnUiThread(project) {
                getService(project, SonarLintToolWindow::class.java).refreshViews()
            }
        }

        // Only show error notification if this wasn't an intentional restart
        if (!intentionalRestart.getAndSet(false)) {
            projectLessNotification(
                null,
                SONARLINT_ERROR_MSG,
                NotificationType.ERROR,
                RestartBackendNotificationAction()
            )
        }
    }

    fun getPid(): Long? {
        return sloop?.pid
    }

    private fun initRpcServer(rpcServer: SonarLintRpcServer): CompletableFuture<Void> {
        val serverConnections = synchronized(connectionDispatchLock) { currentConnectionsById?.values?.toList() }
            ?: getGlobalSettings().serverConnections
        val sonarCloudConnections =
            serverConnections.filter { it.isSonarCloud && it.organizationKey != null }.map { toSonarCloudBackendConnection(it) }
        val sonarQubeConnections =
            serverConnections.filter { !it.isSonarCloud }.map { toSonarQubeBackendConnection(it) }
        // The new backend only knows these connections, so a credentials change for any other name must be held until it is added
        synchronized(connectionInvocationLock) {
            backendConnectionNames = (sonarQubeConnections.map { it.connectionId } + sonarCloudConnections.map { it.connectionId }).toSet()
        }
        val nonDefaultRpcRulesConfigurationByKey =
            getGlobalSettings().rulesByKey.mapValues { StandaloneRuleConfigDto(it.value.isActive, it.value.params) }
        val nodeJsPath = NodeJsSettings.getNodeJsPathForInitialization()?.let { Paths.get(it) }
        val jsTsRequirements = JsTsRequirementsDto(nodeJsPath, null)
        val workDir = Paths.get(PathManager.getTempPath()).resolve("sonarlint")
        // e.g. IntelliJ IDEA 2024.3.2
        val host = "${ApplicationInfo.getInstance().versionName} ${ApplicationInfo.getInstance().fullVersion}"
        return rpcServer.initialize(
            InitializeParams(
                ClientConstantInfoDto(
                    ApplicationInfo.getInstance().versionName,
                    "SonarQube for IDE (SonarLint) - IntelliJ ${getService(SonarLintPlugin::class.java).version} - $host"
                ),
                getTelemetryConstantAttributes(),
                getHttpConfiguration(),
                getSonarCloudAlternativeEnvironment(),
                generateBackendCapabilities(),
                getLocalStoragePath(),
                workDir,
                EnabledLanguages.findEmbeddedPlugins(),
                // the Java analyzer is standalone-only, and the OmniSharp plugin is provided by SonarLint Core
                emptyMap(),
                EnabledLanguages.supportedLanguagesInStandaloneMode,
                EnabledLanguages.extraEnabledLanguagesInConnectedMode,
                emptySet(),
                sonarQubeConnections,
                sonarCloudConnections,
                null,
                nonDefaultRpcRulesConfigurationByKey,
                getGlobalSettings().isFocusOnNewCode,
                LanguageSpecificRequirements(jsTsRequirements, CSharpRuntime.OMNISHARP),
                getGlobalSettings().isAutoTrigger,
                null,
                trackedProjectsLogLevel(),
                LanguageEnablement.current()
            )
        )
    }

    fun syncBackendLogLevel() {
        val level = trackedProjectsLogLevel()
        notifyBackend { it.logService.setLogLevel(SetLogLevelParams(level)) }
    }

    private fun trackedProjectsLogLevel(): LogLevel =
        computeLogLevel(synchronized(projectsOpened) { projectsOpened.toList() })

    private fun generateBackendCapabilities(): Set<BackendCapability> {
        val capabilities = mutableSetOf(
            BackendCapability.EMBEDDED_SERVER,
            BackendCapability.SERVER_SENT_EVENTS,
            BackendCapability.SECURITY_HOTSPOTS,
            BackendCapability.DATAFLOW_BUG_DETECTION,
            BackendCapability.FULL_SYNCHRONIZATION,
            BackendCapability.PROJECT_SYNCHRONIZATION,
            BackendCapability.SMART_NOTIFICATIONS,
            BackendCapability.ISSUE_STREAMING,
            BackendCapability.SCA_SYNCHRONIZATION,
            BackendCapability.PROMOTIONAL_CAMPAIGNS
        )
        if (!System.getProperty("sonarlint.telemetry.disabled", "false").toBoolean()) {
            capabilities.add(BackendCapability.TELEMETRY)
            capabilities.add(BackendCapability.GESSIE_TELEMETRY)
        }
        if (!System.getProperty("sonarlint.monitoring.disabled", "false").toBoolean()) {
            capabilities.add(BackendCapability.MONITORING)
        }
        return capabilities
    }

    private fun getHttpConfiguration(): HttpConfigurationDto {
        return HttpConfigurationDto(
            SslConfigurationDto(getPathProperty("sonarlint.ssl.trustStorePath"), System.getProperty("sonarlint.ssl.trustStorePassword"),
                System.getProperty("sonarlint.ssl.trustStoreType"), getPathProperty("sonarlint.ssl.keyStorePath"), System.getProperty("sonarlint.ssl.keyStorePassword"),
                System.getProperty("sonarlint.ssl.keyStoreType")),
            getTimeoutProperty("sonarlint.http.connectTimeout"), getTimeoutProperty("sonarlint.http.socketTimeout"), getTimeoutProperty("sonarlint.http.connectionRequestTimeout"),
            getTimeoutProperty("sonarlint.http.responseTimeout"))
    }

    private fun getSonarCloudAlternativeEnvironment(): SonarCloudAlternativeEnvironmentDto? {
        val alternateRegions = mutableMapOf<SonarCloudRegion, SonarQubeCloudRegionDto>()

        val sonarCloudUrl = System.getProperty("sonarlint.internal.sonarcloud.url")
        val sonarCloudApiUrl = System.getProperty("sonarlint.internal.sonarcloud.api.url")
        val sonarCloudWebSocketUrl = System.getProperty("sonarlint.internal.sonarcloud.websocket.url")
        if (sonarCloudUrl != null && sonarCloudApiUrl != null && sonarCloudWebSocketUrl != null) {
            alternateRegions[SonarCloudRegion.EU] = SonarQubeCloudRegionDto(URI.create(sonarCloudUrl), URI.create(sonarCloudApiUrl), URI.create(sonarCloudWebSocketUrl))
        }

        val sonarCloudUsUrl = System.getProperty("sonarlint.internal.sonarcloud.us.url")
        val sonarCloudUsApiUrl = System.getProperty("sonarlint.internal.sonarcloud.us.api.url")
        val sonarCloudUsWebSocketUrl = System.getProperty("sonarlint.internal.sonarcloud.us.websocket.url")
        if (sonarCloudUsUrl != null && sonarCloudUsApiUrl != null && sonarCloudUsWebSocketUrl != null) {
            alternateRegions[SonarCloudRegion.US] = SonarQubeCloudRegionDto(URI.create(sonarCloudUsUrl), URI.create(sonarCloudUsApiUrl), URI.create(sonarCloudUsWebSocketUrl))
        }

        val sonarCloudAuUrl = System.getProperty("sonarlint.internal.sonarcloud.au.url")
        val sonarCloudAuApiUrl = System.getProperty("sonarlint.internal.sonarcloud.au.api.url")
        val sonarCloudAuWebSocketUrl = System.getProperty("sonarlint.internal.sonarcloud.au.websocket.url")
        if (sonarCloudAuUrl != null && sonarCloudAuApiUrl != null && sonarCloudAuWebSocketUrl != null) {
            alternateRegions[SonarCloudRegion.AU] = SonarQubeCloudRegionDto(URI.create(sonarCloudAuUrl), URI.create(sonarCloudAuApiUrl), URI.create(sonarCloudAuWebSocketUrl))
        }

        return if (alternateRegions.isEmpty()) null else SonarCloudAlternativeEnvironmentDto(alternateRegions)
    }

    private fun getPathProperty(propertyName: String): Path? {
        val property = System.getProperty(propertyName)
        return property?.let { Paths.get(it) }
    }

    private fun getTimeoutProperty(propertyName: String): Duration? {
        return System.getProperty(propertyName)?.let {
            try {
                Duration.ofMinutes(it.toLong())
            } catch (_: NumberFormatException) {
                try {
                    Duration.parse(it)
                } catch (d: DateTimeParseException) {
                    GlobalLogOutput.get().logError("Timeout property format is not valid", d)
                    null
                }
            }
        }
    }

    private fun getTelemetryConstantAttributes() =
        TelemetryClientConstantAttributesDto("idea", "SonarLint IntelliJ", getService(SonarLintPlugin::class.java).version, getIdeVersionForTelemetry(), mapOf("intellij" to mapOf("jcefSupported" to JcefAvailability.isSupported())))

    private fun getIdeVersionForTelemetry(): String {
        var ideVersion: String
        val appInfo = ApplicationInfo.getInstance()
        ideVersion = appInfo.versionName + " " + appInfo.fullVersion
        val edition = ApplicationNamesInfo.getInstance().editionName
        if (edition != null) {
            ideVersion += " ($edition)"
        }
        return ideVersion
    }

    fun notifyTelemetry(action: (TelemetryRpcService) -> Unit) {
        return notifyBackend { action(it.telemetryService) }
    }

    /** Completes when the AI notification is dispatched to SLCORE, independently of ingestion. */
    fun notifyAiTelemetry(action: (TelemetryRpcService) -> Unit): CompletableFuture<Void> =
        ensureBackendInitialized().thenAcceptAsync { action(it.telemetryService) }

    fun isTelemetryEnabled(): CompletableFuture<Boolean> {
        return requestFromBackend { it.telemetryService.status }.thenApplyAsync { status -> status.isEnabled }
    }

    fun getAllProjects(server: ServerConnection): CompletableFuture<GetAllProjectsResponse> {
        val serverRegion = server.region ?: SonarCloudRegion.EU.name

        val credentials = getService(CredentialsService::class.java).getCredentials(server)
        val params: GetAllProjectsParams = if (server.isSonarCloud) {
            GetAllProjectsParams(TransientSonarCloudConnectionDto(server.organizationKey, credentials,
                SonarCloudRegion.valueOf(serverRegion)))
        } else {
            GetAllProjectsParams(TransientSonarQubeConnectionDto(server.hostUrl, credentials))
        }

        return requestFromBackend { it.connectionService.getAllProjects(params) }
    }

    fun fuzzySearchProjects(server: ServerConnection, searchText: String): CompletableFuture<FuzzySearchProjectsResponse> {
        return dispatchConnectionRequest {
            it.connectionService.fuzzySearchProjects(FuzzySearchProjectsParams(server.name, searchText))
        }
    }

    /**
     * SLI-657
     */
    private fun migrateStoragePath() {
        val oldPath = Paths.get(PathManager.getConfigPath()).resolve("sonarlint/storage")
        val newPath = getLocalStoragePath()
        if (Files.exists(oldPath) && !Files.exists(newPath)) {
            try {
                FileUtils.moveDirectory(oldPath.toFile(), newPath.toFile())
            } catch (e: IOException) {
                getService(GlobalLogOutput::class.java).logError("Unable to migrate storage", e)
            } finally {
                FileUtils.deleteQuietly(oldPath.toFile())
            }
        }
    }

    private fun getLocalStoragePath(): Path = Paths.get(PathManager.getSystemPath()).resolve("sonarlint/storage")

    fun connectionsUpdated(serverConnections: List<ServerConnection>) {
        updateConnections(serverConnections, false)
    }

    private fun updateConnections(serverConnections: List<ServerConnection>, isDraft: Boolean) {
        val scConnections = serverConnections.filter { it.isSonarCloud && it.organizationKey != null }.map { toSonarCloudBackendConnection(it) }
        val sqConnections = serverConnections.filter { !it.isSonarCloud }.map { toSonarQubeBackendConnection(it) }
        val connectionNames = (sqConnections.map { it.connectionId } + scConnections.map { it.connectionId }).toSet()
        dispatchConnectionUpdate(serverConnections, isDraft) {
            it.connectionService.didUpdateConnections(DidUpdateConnectionsParams(sqConnections, scConnections))
            backendConnectionNames = connectionNames
            if (!isDraft) {
                pendingCredentialChanges.retainAll(connectionNames)
            }
            // Re-sent once the connection is known again: the backend may have cached the failed lookup of the absent connection
            val nowKnown = pendingCredentialChanges.filter { name -> name in connectionNames }
            pendingCredentialChanges.removeAll(nowKnown.toSet())
            nowKnown.forEach { name -> it.connectionService.didChangeCredentials(DidChangeCredentialsParams(name)) }
        }
    }

    /**
     * Runs on the connection dispatch chain, so after any connection update already queued. Settings replacing a connection under
     * the same name remove it and add it back in separate drafts, with the new token saved in between. A credentials change
     * reaching the backend while the connection is absent makes it cache the connection as gone, and it does not reconsider
     * when the connection is added back: nothing would be synchronized for it. Hold such a change until the connection is back.
     */
    private fun notifyCredentialsChanged(backend: SonarLintRpcServer, connectionId: String) {
        val knownNames = backendConnectionNames
        if (knownNames != null && connectionId !in knownNames) {
            pendingCredentialChanges.add(connectionId)
        } else {
            backend.connectionService.didChangeCredentials(DidChangeCredentialsParams(connectionId))
        }
    }

    fun discardConnectionDrafts() {
        connectionsUpdated(getGlobalSettings().serverConnections)
    }

    fun getCurrentConnection(connectionId: String): ServerConnection? =
        synchronized(connectionDispatchLock) { currentConnectionsById?.get(connectionId) }

    private fun toSonarQubeBackendConnection(createdConnection: ServerConnection): SonarQubeConnectionConfigurationDto {
        return SonarQubeConnectionConfigurationDto(
            createdConnection.name,
            createdConnection.hostUrl,
            createdConnection.isDisableNotifications
        )
    }

    private fun toSonarCloudBackendConnection(createdConnection: ServerConnection): SonarCloudConnectionConfigurationDto {
        return SonarCloudConnectionConfigurationDto(
            createdConnection.name,
            createdConnection.organizationKey!!,
            createdConnection.region?.let {
                SonarCloudRegion.valueOf(it)
            } ?: SonarCloudRegion.EU,
            createdConnection.isDisableNotifications
        )
    }

    fun projectOpened(project: Project): ConfigurationScopeDto? {
        if (projectsOpened.contains(project)) {
            return null
        }
        projectsOpened.add(project)
        syncBackendLogLevel()
        val binding = getService(project, ProjectBindingManager::class.java).binding
        return toBackendConfigurationScope(project, binding)
    }

    fun projectClosed(project: Project) {
        projectsOpened.remove(project)
        syncBackendLogLevel()
        ModuleManager.getInstance(project).modules.forEach { moduleRemoved(it) }
        val projectId = projectId(project)
        getService(project, HotspotsAvailability::class.java).clear()
        notifyBackend { it.configurationService.didRemoveConfigurationScope(DidRemoveConfigurationScopeParams(projectId)) }
        getService(GlobalBackgroundTaskTracker::class.java).cleanupTasksForProject(project)
    }

    private fun toBackendConfigurationScope(project: Project, binding: ProjectBinding?) =
        ConfigurationScopeDto(projectId(project), null, true, project.name,
            BindingConfigurationDto(binding?.connectionName, binding?.projectKey, areBindingSuggestionsDisabledFor(project)))

    fun projectBound(project: Project, newBinding: ProjectBinding, origin: BindingSuggestionOrigin?) {
        runOnPooledThread(project) {
            notifyBackend {
                if (origin == null) {
                    it.telemetryService.addedManualBindings()
                } else {
                    it.telemetryService.acceptedBindingSuggestion(AcceptedBindingSuggestionParams(origin))
                }
                it.configurationService.didUpdateBinding(
                    DidUpdateBindingParams(
                        projectId(project), BindingConfigurationDto(
                            newBinding.connectionName, newBinding.projectKey, areBindingSuggestionsDisabledFor(project),
                        )
                    )
                )
            }
            newBinding.moduleBindingsOverrides.forEach { (module, projectKey) ->
                val moduleId = moduleId(module)
                notifyBackend {
                    it.configurationService.didUpdateBinding(
                        DidUpdateBindingParams(
                            moduleId, BindingConfigurationDto(
                                // we don't want binding suggestions for modules
                                newBinding.connectionName, projectKey, true
                            )
                        )
                    )
                }
            }
            refreshTaintVulnerabilities(project)
            // Workaround as SLCORE does not always trigger analysis when binding a project, if synchro is already done
            getService(project, AnalysisSubmitter::class.java).autoAnalyzeOpenFiles()
        }
    }

    fun projectUnbound(project: Project) {
        notifyBackend {
            it.configurationService.didUpdateBinding(
                DidUpdateBindingParams(
                    projectId(project),
                    BindingConfigurationDto(null, null, areBindingSuggestionsDisabledFor(project))
                )
            )
        }
        runOnPooledThread {
            refreshTaintVulnerabilities(project)
        }
    }

    // IntelliJ projects contain at least one module. We have to send the project at the same time;
    // Otherwise modules are sent first which can cause issues
    fun modulesAdded(project: Project, modules: List<Module>) {
        val projectScope = projectOpened(project)
        val projectBinding = getService(project, ProjectBindingManager::class.java).binding
        notifyBackend {
            it.configurationService.didAddConfigurationScopes(
                DidAddConfigurationScopesParams(
                    (modules.map { module -> toConfigurationScope(module, projectBinding) } + projectScope).filterNotNull()
                )
            )
        }
        projectScope?.let {
            runOnPooledThread {
                refreshTaintVulnerabilities(project)
            }
        }
    }

    private fun toConfigurationScope(module: Module, projectBinding: ProjectBinding?): ConfigurationScopeDto {
        val moduleProjectKey = getService(module, ModuleBindingManager::class.java).configuredProjectKey
        return ConfigurationScopeDto(
            moduleId(module), projectId(module.project), true, moduleId(module),
            BindingConfigurationDto(projectBinding?.connectionName, projectBinding?.let { moduleProjectKey }, true))
    }

    fun moduleRemoved(module: Module) {
        val project = module.project
        val moduleId = moduleId(module)
        
        // Don't remove if project is disposed (cleanup will happen via projectClosed)
        if (project.isDisposed) {
            GlobalLogOutput.get().log("Skipping module removal for '$moduleId' - project is disposed", ClientLogOutput.Level.DEBUG)
            return
        }
        
        // Verify the module is actually gone from the project
        // This handles the race condition where a module is removed and immediately re-added
        // during project opening/reloading
        if (projectsOpened.contains(project)) {
            val moduleStillExists = computeReadActionSafely(project) {
                ModuleManager.getInstance(project).modules.any { existingModule ->
                    moduleId(existingModule) == moduleId
                }
            } ?: false
            
            if (moduleStillExists) {
                GlobalLogOutput.get().log("Skipping module removal for '$moduleId' - module with same ID still exists (likely reloaded)", ClientLogOutput.Level.DEBUG)
                return
            }
        }
        
        getService(project, HotspotsAvailability::class.java).removeScope(moduleId)
        notifyBackend { it.configurationService.didRemoveConfigurationScope(DidRemoveConfigurationScopeParams(moduleId)) }
    }

    fun moduleUnbound(module: Module) {
        val moduleId = moduleId(module)
        notifyBackend {
            it.configurationService.didUpdateBinding(
                DidUpdateBindingParams(
                    moduleId,
                    BindingConfigurationDto(
                        // we don't want binding suggestions for modules
                        null, null, true
                    )
                )
            )
        }
    }

    private fun areBindingSuggestionsDisabledFor(project: Project) =
        !getSettingsFor(project).isBindingSuggestionsEnabled

    fun bindingSuggestionsDisabled(project: Project) {
        val binding = getService(project, ProjectBindingManager::class.java).binding
        notifyBackend {
            it.configurationService.didUpdateBinding(
                DidUpdateBindingParams(
                    projectId(project),
                    BindingConfigurationDto(binding?.connectionName, binding?.projectKey, true)
                )
            )
        }
    }

    fun getEffectiveRuleDetails(module: Module, ruleKey: String, contextKey: String?): CompletableFuture<GetEffectiveRuleDetailsResponse> {
        val moduleId = moduleId(module)
        return requestFromBackend {
            it.rulesService.getEffectiveRuleDetails(GetEffectiveRuleDetailsParams(moduleId, ruleKey, contextKey))
        }
    }

    fun getEffectiveIssueDetails(module: Module, issueId: UUID): CompletableFuture<GetEffectiveIssueDetailsResponse> {
        val moduleId = moduleId(module)
        return requestFromBackend {
            it.issueService.getEffectiveIssueDetails(GetEffectiveIssueDetailsParams(moduleId, issueId))
        }
    }

    fun getListAllStandaloneRulesDefinitions(): CompletableFuture<ListAllStandaloneRulesDefinitionsResponse> {
        return requestFromBackend { it.rulesService.listAllStandaloneRulesDefinitions() }
    }

    fun getSharedConnectedModeConfigFileContents(project: Project): CompletableFuture<GetSharedConnectedModeConfigFileResponse> {
        val projectId = projectId(project)
        return requestFromBackend {
            it.bindingService.getSharedConnectedModeConfigFileContents(
                GetSharedConnectedModeConfigFileParams(projectId)
            )
        }
    }

    fun getSharedConnectedModeConfigFileContents(module: Module): CompletableFuture<GetSharedConnectedModeConfigFileResponse> {
        val moduleId = moduleId(module)
        return requestFromBackend {
            it.bindingService.getSharedConnectedModeConfigFileContents(
                GetSharedConnectedModeConfigFileParams(moduleId)
            )
        }
    }

    fun getStandaloneRuleDetails(params: GetStandaloneRuleDescriptionParams): CompletableFuture<GetStandaloneRuleDescriptionResponse> {
        return requestFromBackend { it.rulesService.getStandaloneRuleDetails(params) }
    }

    fun updateStandaloneRulesConfiguration(nonDefaultRulesConfigurationByKey: Map<String, SonarLintGlobalSettings.Rule>) {
        val nonDefaultRpcRulesConfigurationByKey = nonDefaultRulesConfigurationByKey.mapValues { StandaloneRuleConfigDto(it.value.isActive, it.value.params) }
        notifyBackend { it.rulesService.updateStandaloneRulesConfiguration(UpdateStandaloneRulesConfigurationParams(nonDefaultRpcRulesConfigurationByKey)) }
    }

    fun helpGenerateUserToken(serverUrl: String): CompletableFuture<HelpGenerateUserTokenResponse> {
        return requestFromBackend {
            it.connectionService.helpGenerateUserToken(
                HelpGenerateUserTokenParams(serverUrl, UtmParameters.CREATE_SQC_TOKEN.toDto())
            )
        }
    }

    fun openHotspotInBrowser(module: Module, hotspotKey: String) {
        val configScopeId = moduleId(module)
        notifyBackend {
            it.hotspotService.openHotspotInBrowser(
                OpenHotspotInBrowserParams(
                    configScopeId,
                    hotspotKey
                )
            )
        }
    }

    fun openDependencyRiskInBrowser(project: Project, riskId: UUID) {
        val configScopeId = projectId(project)
        notifyBackend {
            it.dependencyRiskService.openDependencyRiskInBrowser(
                OpenDependencyRiskInBrowserParams(configScopeId, riskId)
            )
        }
    }

    fun checkLocalSecurityHotspotDetectionSupported(project: Project): CompletableFuture<CheckLocalDetectionSupportedResponse> {
        return requestFromBackend {
            it.hotspotService.checkLocalDetectionSupported(
                CheckLocalDetectionSupportedParams(
                    projectId(project)
                )
            )
        }
    }

    fun changeStatusForHotspot(module: Module, hotspotKey: String, newStatus: HotspotStatus): CompletableFuture<Void> {
        val moduleId = moduleId(module)
        return requestFromBackend {
            it.hotspotService.changeStatus(
                ChangeHotspotStatusParams(
                    moduleId,
                    hotspotKey,
                    newStatus
                )
            )
        }
    }

    fun markAsResolved(module: Module, issueKey: String, newStatus: IssueResolutionStatus, isTaintVulnerability: Boolean): CompletableFuture<Void> {
        val moduleId = moduleId(module)
        return requestFromBackend {
            it.issueService.changeStatus(
                ChangeIssueStatusParams(
                    moduleId,
                    issueKey,
                    ResolutionStatus.valueOf(newStatus.name),
                    isTaintVulnerability
                )
            )
        }
    }

    fun reopenIssue(module: Module, issueId: String, isTaintIssue: Boolean): CompletableFuture<ReopenIssueResponse> {
        val moduleId = moduleId(module)
        return requestFromBackend { it.issueService.reopenIssue(ReopenIssueParams(moduleId, issueId, isTaintIssue)) }
    }

    fun addCommentOnIssue(module: Module, issueKey: String, comment: String): CompletableFuture<Void> { 
        val moduleId = moduleId(module)
        return requestFromBackend { it.issueService.addComment(AddIssueCommentParams(moduleId, issueKey, comment)) }
    }

    fun checkStatusChangePermitted(connectionId: String, hotspotKey: String): CompletableFuture<CheckStatusChangePermittedResponse> {
        return requestFromBackend { it.hotspotService.checkStatusChangePermitted(CheckStatusChangePermittedParams(connectionId, hotspotKey)) }
    }

    fun checkIssueStatusChangePermitted(
        connectionId: String,
        issueKey: String,
    ): CompletableFuture<issueCheckStatusChangePermittedResponse> {
        return requestFromBackend {
            it.issueService.checkStatusChangePermitted(
                issueCheckStatusChangePermittedParams(connectionId, issueKey)
            )
        }
    }

    fun changeStatusForDependencyRisk(project: Project, dependencyRiskKey: UUID, transition: DependencyRiskTransition, comment: String?): CompletableFuture<Void> {
        val projectId = projectId(project)
        return requestFromBackend { it.dependencyRiskService
            .changeStatus(ChangeDependencyRiskStatusParams(projectId, dependencyRiskKey, transition, comment))
        }
    }

    fun didVcsRepoChange(project: Project) {
        notifyBackend { it.sonarProjectBranchService.didVcsRepositoryChange(DidVcsRepositoryChangeParams(projectId(project))) }
    }

    fun validateConnection(server: ServerConnection): CompletableFuture<ValidateConnectionResponse> {
        val serverRegion = server.region ?: SonarCloudRegion.EU.name

        val credentials: Either<TokenDto, UsernamePasswordDto> =
            getService(CredentialsService::class.java).getCredentials(server)
        val params: ValidateConnectionParams = if (server.isSonarCloud) {
            ValidateConnectionParams(TransientSonarCloudConnectionDto(server.organizationKey,
                credentials, SonarCloudRegion.valueOf(serverRegion)))
        } else {
            ValidateConnectionParams(TransientSonarQubeConnectionDto(server.hostUrl, credentials))
        }
        return requestFromBackend { it.connectionService.validateConnection(params) }
    }

    fun listUserOrganizations(server: ServerConnection): CompletableFuture<ListUserOrganizationsResponse> {
        val serverRegion = server.region ?: SonarCloudRegion.EU.name

        val credentials = getService(CredentialsService::class.java).getCredentials(server)
        val params = ListUserOrganizationsParams(credentials,
            SonarCloudRegion.valueOf(serverRegion))
        return requestFromBackend { it.connectionService.listUserOrganizations(params) }
    }

    fun getOrganization(server: ServerConnection, organizationKey: String):
        CompletableFuture<GetOrganizationResponse> {
        val serverRegion = server.region ?: SonarCloudRegion.EU.name

        val credentials = getService(CredentialsService::class.java).getCredentials(server)
        val params = GetOrganizationParams(credentials, organizationKey,
            SonarCloudRegion.valueOf(serverRegion))
        return requestFromBackend { it.connectionService.getOrganization(params) }
    }

    fun getNewCodePeriodText(project: Project): CompletableFuture<String> {
        // simplification as we ignore module bindings
        return requestFromBackend { it.newCodeService.getNewCodeDefinition(GetNewCodeDefinitionParams(projectId(project))) }
            .thenApplyAsync { response -> if (response.isSupported) response.description else "(unsupported new code definition)" }
            .exceptionally { e ->
                SonarLintConsole.get(project).error("Error while getting new code period", e)
                "(unknown code period)"
            }
    }

    fun triggerTelemetryForFocusOnNewCode() {
        notifyBackend { it.newCodeService.didToggleFocus() }
    }

    fun restartBackendService(forced: Boolean = false) {
        runOnPooledThread {
            if (!forced && isAlive()) {
                return@runOnPooledThread
            }

            if (forced) {
                intentionalRestart.set(true)

                // Properly shut down current backend and wait for it to exit
                val currentSloop = sloop
                if (currentSloop != null && currentSloop.isAlive) {
                    try {
                        dispose()
                        // Wait for the process to actually exit
                        currentSloop.onExit()[10, TimeUnit.SECONDS]
                    } catch (_: Exception) {
                        GlobalLogOutput.get().log("Error during backend shutdown, proceeding with restart", ClientLogOutput.Level.DEBUG)
                    }
                }
            }

            // Reset everything for clean restart
            synchronized(connectionDispatchLock) {
                synchronized(connectionInvocationLock) {
                    connectionDispatchGeneration++
                    connectionDispatchTail = CompletableFuture.completedFuture(null)
                    backendConnectionNames = null
                    pendingCredentialChanges.clear()
                    initializationTriedOnce.set(false)
                    backendFuture = CompletableFuture()
                    sloop = null
                }
            }

            // Start the new backend
            ensureBackendInitialized().thenAcceptAsync { catchUpWithBackend(it) }
        }
    }

    private fun catchUpWithBackend(rpcServer: SonarLintRpcServer) {
        ProjectManager.getInstance().openProjects.forEach { project ->
            runOnUiThread(project) {
                getService(project, SonarLintToolWindow::class.java).refreshViews()
            }

            val binding = getService(project, ProjectBindingManager::class.java).binding
            rpcServer.configurationService.didAddConfigurationScopes(
                DidAddConfigurationScopesParams(
                    listOf(
                        toBackendConfigurationScope(
                            project,
                            binding
                        )
                    )
                )
            )
            refreshTaintVulnerabilities(project)

            rpcServer.configurationService.didAddConfigurationScopes(
                DidAddConfigurationScopesParams(
                    ModuleManager.getInstance(project).modules.map { toConfigurationScope(it, binding) }
                )
            )
        }
    }

    companion object {
        @JvmStatic
        fun computeLogLevel(projects: Collection<Project>): LogLevel {
            val verboseEnabled = projects.any { !it.isDisposed && getSettingsFor(it).isVerboseEnabled }
            return if (verboseEnabled) LogLevel.DEBUG else LogLevel.INFO
        }

        fun projectId(project: Project) = project.projectFilePath ?: "DEFAULT_PROJECT"

        fun moduleId(module: Module): String {
            val moduleName = getSettingsFor(module.project).moduleMapping[module.name] ?: module.name
            return "${projectId(module.project)}_${moduleName}"
        }

        fun findModule(configScopeId: String): Module? {
            return ProjectManager.getInstance().openProjects.firstNotNullOfOrNull { project ->
                val projectId = projectId(project)
                if (configScopeId.startsWith(projectId + '_')) {
                    val searchedModuleName = configScopeId.substring(projectId.length + 1)
                    val mapping = getSettingsFor(project).moduleMapping.filterValues { scopeId -> scopeId == searchedModuleName }.keys
                    val currentModuleName = if (mapping.isNotEmpty()) mapping.first() else searchedModuleName
                    return@firstNotNullOfOrNull ModuleManager.getInstance(project).modules.firstOrNull { module -> module.name == currentModuleName }
                }
                return@firstNotNullOfOrNull null
            }
        }

        fun findProject(configScopeId: String): Project? {
            return ProjectManager.getInstance().openProjects.find { projectId(it) == configScopeId }
        }

        /**
         * The project of a configuration scope, which is the project itself or one of its modules, unless it is closing or not
         * initialized yet. Every callback that gets a project service must use this: SLCORE can call back after the project
         * closed, or while a light test project is disposed between tests, and getting a service then fails to create it, which
         * the platform keeps for the project.
         */
        fun findUsableProject(configScopeId: String): Project? {
            return (findModule(configScopeId)?.project ?: findProject(configScopeId))?.takeIf { isUsable(it) }
        }

        /** Like [findUsableProject], but only for the scope of the project itself: a module scope gives nothing. */
        fun findUsableProjectScope(configScopeId: String): Project? {
            return findProject(configScopeId)?.takeIf { isUsable(it) }
        }

        fun isUsable(project: Project): Boolean = !project.isDisposed && project.isInitialized
    }

    override fun dispose() {
        GlobalLogOutput.get().log("Shutting down backend service...", ClientLogOutput.Level.INFO)
        try {
            backendFuture
                .thenCompose { it.shutdown() }
                .get(5, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            GlobalLogOutput.get().log("Backend shutdown timed out after 5 seconds", ClientLogOutput.Level.WARN)
        } catch (e: Exception) {
            GlobalLogOutput.get().logError("Error during backend shutdown: ${e.message}", e)
        }
    }

    fun refreshTaintVulnerabilities(project: Project) {
        if (project.isDisposed) return
        val projectId = projectId(project)
        val cache = getService(project, TaintVulnerabilitiesCache::class.java)
        val revision = cache.incrementalRevision
        requestFromBackend { it.taintVulnerabilityTrackingService.listAll(ListAllParams(projectId, true)) }
            .thenAccept { response ->
                if (project.isDisposed) return@thenAccept
                // Waiting synchronously for a read lock in the common pool can deadlock project disposal.
                ReadAction.nonBlocking(Callable {
                    val taintVulnerabilityMatcher = TaintVulnerabilityMatcher(project)
                    response.taintVulnerabilities.map { taintVulnerabilityMatcher.match(it) }
                })
                    // expireWith takes a synchronous read lock during submission on IntelliJ 2024.2.
                    .expireWhen { project.isDisposed }
                    .finishOnUiThread(ModalityState.defaultModalityState()) { localTaintVulnerabilities ->
                        if (!project.isDisposed) {
                            if (cache.replaceIfUnchanged(revision, localTaintVulnerabilities)) {
                                getService(project, SonarLintToolWindow::class.java).refreshViews()
                            } else {
                                refreshTaintVulnerabilities(project)
                            }
                        }
                    }
                    .submit(AppExecutorUtil.getAppExecutorService())
            }
    }

    fun getExcludedFiles(module: Module, files: Collection<VirtualFile>): List<VirtualFile> {
        val filesByUri = files.associateBy { toURI(it) }
        return try {
            val moduleId = moduleId(module)
            requestFromBackend {
                it.fileService.getFilesStatus(
                    GetFilesStatusParams(
                        mapOf(
                            moduleId to filesByUri.keys.filterNotNull().toList()
                        )
                    )
                )
            }
                .thenApplyAsync { response -> response.fileStatuses.filterValues { it.isExcluded }.keys.mapNotNull { filesByUri[it] } }
                .join()
        } catch (_: CancellationException) {
            SonarLintConsole.get(module.project).debug("The request to retrieve file exclusions has been canceled")
            emptyList()
        } catch (e: Exception) {
            if (!module.isDisposed) {
                SonarLintConsole.get(module.project).error("Error when retrieving excluded files", e)
            }
            emptyList()
        }
    }

    fun getAutoDetectedNodeJs(): CompletableFuture<NodeJsSettings?> {
        return requestFromBackend { it.analysisService.autoDetectedNodeJs }.thenApplyAsync { response ->
            response.details?.let { NodeJsSettings(it.path, it.version) }
        }
    }

    fun changeClientNodeJsPath(nodeJsPath: Path?): CompletableFuture<NodeJsSettings?> {
        return requestFromBackend { it.analysisService.didChangeClientNodeJsPath(DidChangeClientNodeJsPathParams(nodeJsPath)) }
            .thenApplyAsync { response ->
                response.details?.let { NodeJsSettings(it.path, it.version) }
            }
    }

    // Only include file content when modifying or opening a file
    fun updateFileSystem(filesByModule: Map<Module, List<VirtualFileEvent>>, includeFileContent: Boolean) {
        val deletedFileUris = filesByModule.values
            .flatMap { it.filter { event -> event.type == ModuleFileEvent.Type.DELETED } }
            .mapNotNull { toURI(it.virtualFile) }

        val addedFiles = filesByModule.entries.flatMap { (module, events) ->
            gatherClientFiles(module, ModuleFileEvent.Type.CREATED, events, includeFileContent)
        }

        val changedFiles = filesByModule.entries.flatMap { (module, events) ->
            gatherClientFiles(module, ModuleFileEvent.Type.MODIFIED, events, includeFileContent)
        }

        if (addedFiles.isNotEmpty() || changedFiles.isNotEmpty() || deletedFileUris.isNotEmpty()) {
            notifyBackend { it.fileService.didUpdateFileSystem(DidUpdateFileSystemParams(addedFiles, changedFiles, deletedFileUris)) }
        }
    }

    private fun gatherClientFiles(
        module: Module,
        type: ModuleFileEvent.Type,
        events: List<VirtualFileEvent>,
        shouldIncludeContent: Boolean,
    ): List<ClientFileDto> {
        val filesOfType = events.filter { it.type == type }
        val virtualFiles = filesOfType.map { it.virtualFile }.toList()
        val contributedLanguages = collectContributedLanguages(module, virtualFiles)
        val moduleId = moduleId(module)
        return filesOfType.mapNotNull {
            val relativePath = getRelativePathForAnalysis(module, it.virtualFile) ?: return@mapNotNull null
            val forcedLanguage = contributedLanguages[it.virtualFile]?.let { fl -> Language.valueOf(fl.name) }
            SonarLintIntelliJClient.toClientFileDto(
                module.project,
                moduleId,
                it.virtualFile,
                relativePath,
                forcedLanguage,
                shouldIncludeContent,
            )
        }
    }

    fun changeAutomaticAnalysisSetting(analysisEnabled: Boolean) {
        return notifyBackend { it.analysisService.didChangeAutomaticAnalysisSetting(DidChangeAutomaticAnalysisSettingParams(analysisEnabled)) }
    }

    fun suggestAiCodeFixSuggestion(module: Module, issueId: UUID): CompletableFuture<SuggestFixResponse> {
        val moduleId = moduleId(module)
        return requestFromBackend { it.aiCodeFixRpcService.suggestFix(SuggestFixParams(moduleId, issueId)) }
    }

    fun isAlive(): Boolean {
        return sloop?.isAlive == true
    }

    fun didOpenFile(project: Project, file: VirtualFile) {
        val projectId = projectId(project)
        toURI(file)?.let { uri -> notifyBackend { it.fileService.didOpenFile(DidOpenFileParams(projectId, uri)) } }
    }

    fun didOpenFile(module: Module, file: VirtualFile) {
        val moduleId = moduleId(module)
        toURI(file)?.let { uri -> notifyBackend { it.fileService.didOpenFile(DidOpenFileParams(moduleId, uri)) } }
    }

    fun didCloseFile(module: Module, file: VirtualFile) {
        val moduleId = moduleId(module)
        toURI(file)?.let { uri -> notifyBackend { it.fileService.didCloseFile(DidCloseFileParams(moduleId, uri)) } }
    }

    fun didCloseFile(project: Project, file: VirtualFile) {
        val projectId = projectId(project)
        toURI(file)?.let { uri -> notifyBackend { it.fileService.didCloseFile(DidCloseFileParams(projectId, uri)) } }
    }

    fun analyzeFileList(module: Module, files: List<VirtualFile>): CompletableFuture<ForceAnalyzeResponse> {
        val moduleId = moduleId(module)
        val filesURI = files.map { file -> toURI(file) }
        return requestFromBackend { it.analysisService.analyzeFileList(AnalyzeFileListParams(moduleId, filesURI)) }
    }

    fun analyzeOpenFiles(module: Module): CompletableFuture<ForceAnalyzeResponse> {
        val moduleId = moduleId(module)
        return requestFromBackend { it.analysisService.analyzeOpenFiles(AnalyzeOpenFilesParams(moduleId)) }
    }

    fun analyzeFullProject(module: Module): CompletableFuture<ForceAnalyzeResponse> {
        val moduleId = moduleId(module)
        return requestFromBackend { it.analysisService.analyzeFullProject(AnalyzeFullProjectParams(moduleId, false)) }
    }

    fun analyzeVCSChangedFiles(module: Module): CompletableFuture<ForceAnalyzeResponse> {
        val moduleId = moduleId(module)
        return requestFromBackend { it.analysisService.analyzeVCSChangedFiles(AnalyzeVCSChangedFilesParams(moduleId)) }
    }

    fun cancelTask(taskId: String) {
        return notifyBackend { it.taskProgressRpcService.cancelTask(CancelTaskParams(taskId)) }
    }

    fun checkIfDependencyRiskSupported(project: Project): CompletableFuture<CheckDependencyRiskSupportedResponse> {
        val projectId = projectId(project)
        return requestFromBackend { it.dependencyRiskService.checkSupported(CheckDependencyRiskSupportedParams(projectId)) }
    }

    fun getPluginStatuses(project: Project): CompletableFuture<GetPluginStatusesResponse> {
        val projectId = projectId(project)
        return dispatchConnectionRequest { it.pluginService.getPluginStatuses(GetPluginStatusesParams(projectId)) }
    }

    fun getStandalonePluginStatuses(): CompletableFuture<GetPluginStatusesResponse> {
        return dispatchConnectionRequest { it.pluginService.getPluginStatuses(GetPluginStatusesParams(null)) }
    }

    /**
     * Runs on the connection dispatch chain, like connection updates, so rapid selections reach the backend in order and
     * a status fetch made afterwards sees the latest one.
     */
    fun setStandaloneEnabledLanguages(languages: Set<Language>) {
        dispatchConnectionAction { it.pluginService.setStandaloneEnabledLanguages(SetStandaloneEnabledLanguagesParams(languages)) }
    }

    /** @return a future that fails when the request could not be sent to the backend */
    fun retryStandaloneDownload(language: Language): CompletableFuture<Void> =
        ensureBackendInitialized().thenAcceptAsync { it.pluginService.retryDownload(RetryDownloadParams(null, language)) }

    fun getAiIntegrationState(project: Project?, detectedAgents: List<AiAgent>): CompletableFuture<AiIntegrationSnapshot> {
        val params = GetAiIntegrationStateParams(
            AiIntegrationHost.INTELLIJ,
            detectedAgents,
            AiIntegrationScope.GLOBAL,
            project?.let(::projectId),
            true
        )
        return requestFromBackend { it.aiAgentService.getIntegrationState(params) }
            .thenApply(::toAiIntegrationSnapshot)
    }

    fun uninstallCli(): CompletableFuture<UninstallCliResponse> =
        requestFromBackend { it.aiAgentService.uninstallCli() }

    fun prepareInstallCliCommand(): CompletableFuture<CliCommand> =
        requestFromBackend { it.aiAgentService.prepareInstallCommand() }.thenApply(::toCliCommand)

    fun prepareAuthenticateCliCommand(connectionId: String?): CompletableFuture<CliCommand> =
        requestFromBackend {
            it.aiAgentService.prepareAuthenticateCommand(PrepareAuthenticateCliCommandParams(null, null, connectionId))
        }.thenApply(::toCliCommand)

    fun authenticateCliWithConnection(connectionId: String): CompletableFuture<AuthenticateCliWithConnectionResponse> {
        val result = CompletableFuture<AuthenticateCliWithConnectionResponse>()
        val rpcRequest = AtomicReference<CompletableFuture<AuthenticateCliWithConnectionResponse>>()
        result.whenComplete { _, _ ->
            if (result.isCancelled) rpcRequest.get()?.cancel(true)
        }
        ensureBackendInitialized().thenAcceptAsync { backend ->
            if (!result.isCancelled) {
                val request = backend.aiAgentService.authenticateCliWithConnection(AuthenticateCliWithConnectionParams(connectionId))
                rpcRequest.set(request)
                if (result.isCancelled) {
                    request.cancel(true)
                } else {
                    request.whenComplete { response, error ->
                        if (error == null) result.complete(response) else result.completeExceptionally(error)
                    }
                }
            }
        }.whenComplete { _, error ->
            if (error != null) result.completeExceptionally(error)
        }
        return result
    }

    fun prepareIntegrateCliCommand(agent: AiAgent): CompletableFuture<CliCommand> =
        requestFromBackend {
            it.aiAgentService.prepareIntegrateCommand(PrepareIntegrateCliCommandParams(agent))
        }.thenApply(::toCliCommand)

    private fun toCliCommand(response: PrepareCliCommandResponse) =
        CliCommand(response.executable, response.arguments.toList(), response.isInteractive)

    fun inspectMcpConfiguration(agent: AiAgent, content: String): CompletableFuture<McpConfigurationInspectionResponse> =
        requestFromBackend {
            it.aiAgentService.inspectMcpConfiguration(
                McpConfigurationInspectionParams(agent, content)
            )
        }

    fun planMcpConfigurationUpdate(
        agent: AiAgent,
        content: String,
        sonarMcpConfiguration: String
    ): CompletableFuture<McpConfigurationUpdatePlanResponse> = requestFromBackend {
        it.aiAgentService.planMcpConfigurationUpdate(
            McpConfigurationUpdateParams(agent, content, sonarMcpConfiguration)
        )
    }

    fun generateMcpConfiguration(connectionId: String, token: String): CompletableFuture<String> =
        requestFromBackend {
            it.connectionService.getMCPServerConfiguration(
                GetMCPServerConfigurationParams(connectionId, token)
            )
        }.thenApply { it.jsonConfiguration }

}
