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
package org.sonarlint.intellij.messages

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.util.messages.Topic
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto

/**
 * Published once, on the application bus, for the standalone snapshot and for every configuration scope. Listeners
 * subscribe on the application bus and filter on the scope. The application bus does not rebroadcast onto project
 * buses, so a listener subscribed on a project bus receives nothing.
 */
val PLUGIN_STATUS_CHANGE_TOPIC = Topic.create(
    "Plugin status change events",
    PluginStatusChangeListener::class.java,
    Topic.BroadcastDirection.NONE,
)

fun interface PluginStatusChangeListener {

    /**
     * @param configScopeId null is the standalone snapshot. Global settings listen for that, because they are not a project scope.
     */
    fun pluginStatusesChanged(configScopeId: String?, pluginStatuses: List<PluginStatusDto>)

}

/**
 * Bus listeners run on the publisher's thread. The settings dialog is modal, so the Swing update is scheduled for any modality
 * and runs on the EDT while that dialog is open.
 */
internal fun onPluginStatusUiThread(update: () -> Unit) {
    val application = ApplicationManager.getApplication()
    if (application.isDispatchThread) {
        update()
    } else {
        application.invokeLater(update, ModalityState.any())
    }
}

internal fun mergePluginStatuses(current: List<PluginStatusDto>, updates: List<PluginStatusDto>): List<PluginStatusDto> {
    if (current.isEmpty()) {
        return updates
    }
    val updatesByLanguage = updates.mapNotNull { status -> status.language?.let { it to status } }.toMap()
    val merged = current.map { row ->
        val language = row.language
        if (language != null && language in updatesByLanguage) updatesByLanguage.getValue(language) else row
    }
    val shown = merged.mapNotNull { it.language }.toSet()
    return merged + updates.filter { it.language != null && it.language !in shown }
}

/**
 * Combines a fetched list of plugin statuses with the notifications received while that fetch was in flight. A
 * notification may carry only some languages, so it overrides the fetched rows of those languages only.
 * Fetches may overlap: a fetch is shown unless a newer one has already been shown.
 * Not thread-safe: call it from the UI thread.
 */
internal class PluginStatusFetchTracker {
    private var lastStarted = 0
    private var lastShown = 0
    /** Notifications received since each in-flight fetch started, by fetch generation */
    private val notifiedDuringFetch = sortedMapOf<Int, List<PluginStatusDto>>()

    /**
     * @return the generation to pass to [fetched] when this fetch completes
     */
    fun startFetch(): Int {
        val generation = ++lastStarted
        notifiedDuringFetch[generation] = emptyList()
        return generation
    }

    fun notified(statuses: List<PluginStatusDto>) {
        notifiedDuringFetch.replaceAll { _, notified -> mergePluginStatuses(notified, statuses) }
    }

    /**
     * Forgets a fetch that failed, so that its notification buffer does not linger.
     */
    fun failed(fetchGeneration: Int) {
        notifiedDuringFetch.remove(fetchGeneration)
    }

    internal fun inFlightFetches() = notifiedDuringFetch.size

    /**
     * @return the statuses to show, or null when a newer fetch has already been shown
     */
    fun fetched(fetchGeneration: Int, statuses: List<PluginStatusDto>): List<PluginStatusDto>? {
        val notified = notifiedDuringFetch[fetchGeneration].orEmpty()
        // This fetch and every older one are no longer in flight
        notifiedDuringFetch.headMap(fetchGeneration + 1).clear()
        if (fetchGeneration < lastShown) {
            return null
        }
        lastShown = fetchGeneration
        return mergePluginStatuses(statuses, notified)
    }
}
