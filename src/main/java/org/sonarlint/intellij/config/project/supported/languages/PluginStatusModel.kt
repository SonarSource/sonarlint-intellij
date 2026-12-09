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
package org.sonarlint.intellij.config.project.supported.languages

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import java.util.concurrent.CompletableFuture
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.messages.PLUGIN_STATUS_CHANGE_TOPIC
import org.sonarlint.intellij.messages.PluginStatusChangeListener
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

/**
 * Current plugin statuses of one scope: the standalone snapshot, or one project. [refresh] fetches them from SLCORE and
 * every status pushed for that scope is merged in. A push can carry only some languages and is newer than a fetch still
 * in flight, so it wins for its languages when that fetch completes. A fetch completing after a newer one was applied
 * is dropped. Listeners registered with [onChange] are called on the UI thread, which owns the whole state.
 */
class PluginStatusModel internal constructor(
    private val fetchStatuses: () -> CompletableFuture<List<PluginStatusDto>>,
    private val onFetchFailure: (Throwable) -> Unit,
    private val runOnUiThread: (() -> Unit) -> Unit,
) {
    var statuses: List<PluginStatusDto> = emptyList()
        private set
    private val listeners = mutableListOf<(List<PluginStatusDto>) -> Unit>()
    private var disposeSubscription: () -> Unit = {}
    private var disposed = false
    private var fetchesStarted = 0
    private var newestFetchApplied = 0
    /** For each pushed language, the number of fetches started when it was last pushed */
    private val pushedAfterFetch = mutableMapOf<Language, Int>()

    fun onChange(listener: (List<PluginStatusDto>) -> Unit) {
        listeners.add(listener)
    }

    fun refresh() {
        val fetch = ++fetchesStarted
        fetchStatuses()
            .thenAccept { fetched -> runOnUiThread { fetched(fetch, fetched) } }
            .exceptionally { error ->
                onFetchFailure(error)
                null
            }
    }

    fun dispose() {
        disposed = true
        listeners.clear()
        disposeSubscription()
    }

    internal fun pushed(pushed: List<PluginStatusDto>) {
        if (disposed) {
            return
        }
        pushed.mapNotNull { it.language }.forEach { pushedAfterFetch[it] = fetchesStarted }
        show(merge(statuses, pushed))
    }

    private fun fetched(fetch: Int, fetched: List<PluginStatusDto>) {
        if (disposed || fetch < newestFetchApplied) {
            return
        }
        newestFetchApplied = fetch
        val pushedSinceStart = statuses.filter { status ->
            status.language?.let { pushedAfterFetch[it] }?.let { it >= fetch } ?: false
        }
        show(merge(fetched, pushedSinceStart))
    }

    private fun show(next: List<PluginStatusDto>) {
        statuses = next
        listeners.toList().forEach { it(next) }
    }

    private fun listenTo(acceptsScope: (String?) -> Boolean): PluginStatusModel {
        val connection = ApplicationManager.getApplication().messageBus.connect()
        connection.subscribe(PLUGIN_STATUS_CHANGE_TOPIC, PluginStatusChangeListener { configScopeId, pushed ->
            if (acceptsScope(configScopeId)) {
                runOnUiThread { pushed(pushed) }
            }
        })
        disposeSubscription = { connection.disconnect() }
        return this
    }

    companion object {
        fun standalone(onFetchFailure: (Throwable) -> Unit) = PluginStatusModel(
            { getService(BackendService::class.java).getStandalonePluginStatuses().thenApply { it.pluginStatuses } },
            onFetchFailure,
            ::onUiThread,
        ).listenTo { configScopeId -> configScopeId == null }

        fun forProject(project: Project, onFetchFailure: (Throwable) -> Unit) = PluginStatusModel(
            { getService(BackendService::class.java).getPluginStatuses(project).thenApply { it.pluginStatuses } },
            onFetchFailure,
            ::onUiThread,
        ).listenTo { configScopeId -> belongsTo(project, configScopeId) }

        private fun belongsTo(project: Project, configScopeId: String?): Boolean {
            if (configScopeId == null || project.isDisposed) {
                return false
            }
            return BackendService.findProject(configScopeId) == project || BackendService.findModule(configScopeId)?.project == project
        }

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

        /** A push can carry only some languages: it replaces the rows of those languages and adds the missing ones. */
        private fun merge(current: List<PluginStatusDto>, updates: List<PluginStatusDto>): List<PluginStatusDto> {
            if (current.isEmpty()) {
                return updates
            }
            val updatesByLanguage = updates.mapNotNull { status -> status.language?.let { it to status } }.toMap()
            val merged = current.map { row -> row.language?.let { updatesByLanguage[it] } ?: row }
            val shown = merged.mapNotNull { it.language }.toSet()
            return merged + updates.filter { it.language != null && it.language !in shown }
        }
    }
}
