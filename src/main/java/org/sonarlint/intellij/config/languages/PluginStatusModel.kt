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
package org.sonarlint.intellij.config.languages

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import java.util.concurrent.CompletableFuture
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.messages.PLUGIN_STATUS_CHANGE_TOPIC
import org.sonarlint.intellij.messages.PluginStatusChangeListener
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto

/**
 * Current plugin statuses of one scope: the standalone snapshot, or one project. [refresh] fetches them from SLCORE and
 * every status pushed for that scope is a full snapshot of all the languages. Each fetch and each push gets a revision
 * when it starts, or arrives: a fetch is dropped when something newer was applied meanwhile. [onChange] and
 * [onFetchFailure] are called on the UI thread, which owns the whole state.
 */
class PluginStatusModel internal constructor(
    private val fetchStatuses: () -> CompletableFuture<List<PluginStatusDto>>,
    private val onChange: (List<PluginStatusDto>) -> Unit,
    private val onFetchFailure: (Throwable) -> Unit,
    private val runOnUiThread: (() -> Unit) -> Unit,
) : Disposable {
    var statuses: List<PluginStatusDto> = emptyList()
        private set
    private var disposed = false
    private var nextRevision = 0
    private var appliedRevision = 0

    fun refresh() {
        runOnUiThread {
            val revision = ++nextRevision
            fetchStatuses()
                .thenAccept { fetched -> runOnUiThread { apply(revision, fetched) } }
                .exceptionally { error ->
                    runOnUiThread { if (!disposed) onFetchFailure(error) }
                    null
                }
        }
    }

    override fun dispose() {
        runOnUiThread { disposed = true }
    }

    internal fun pushed(snapshot: List<PluginStatusDto>) {
        apply(++nextRevision, snapshot)
    }

    private fun apply(revision: Int, snapshot: List<PluginStatusDto>) {
        if (disposed || revision <= appliedRevision) {
            return
        }
        appliedRevision = revision
        statuses = snapshot
        onChange(snapshot)
    }

    private fun listenTo(acceptsScope: (String?) -> Boolean): PluginStatusModel {
        ApplicationManager.getApplication().messageBus.connect(this)
            .subscribe(PLUGIN_STATUS_CHANGE_TOPIC, PluginStatusChangeListener { configScopeId, snapshot ->
                if (acceptsScope(configScopeId)) {
                    runOnUiThread { pushed(snapshot) }
                }
            })
        return this
    }

    companion object {
        fun standalone(onChange: (List<PluginStatusDto>) -> Unit, onFetchFailure: (Throwable) -> Unit) = PluginStatusModel(
            { getService(BackendService::class.java).getStandalonePluginStatuses().thenApply { it.pluginStatuses } },
            onChange,
            onFetchFailure,
            ::onUiThread,
        ).listenTo { configScopeId -> configScopeId == null }

        fun forProject(project: Project, onChange: (List<PluginStatusDto>) -> Unit, onFetchFailure: (Throwable) -> Unit) = PluginStatusModel(
            { getService(BackendService::class.java).getPluginStatuses(project).thenApply { it.pluginStatuses } },
            onChange,
            onFetchFailure,
            ::onUiThread,
        ).listenTo { configScopeId -> belongsTo(project, configScopeId) }

        private fun belongsTo(project: Project, configScopeId: String?): Boolean =
            !project.isDisposed && configScopeId == BackendService.projectId(project)

        /**
         * Bus listeners and fetch callbacks run on other threads. The settings dialog is modal, so the update is
         * scheduled for any modality and runs on the EDT while that dialog is open.
         */
        private fun onUiThread(update: () -> Unit) {
            val application = ApplicationManager.getApplication()
            if (application.isDispatchThread) {
                update()
            } else {
                application.invokeLater(update, ModalityState.any())
            }
        }
    }
}
