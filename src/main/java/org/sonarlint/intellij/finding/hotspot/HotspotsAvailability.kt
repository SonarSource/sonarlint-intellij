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
package org.sonarlint.intellij.finding.hotspot

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import org.sonarlint.intellij.messages.HOTSPOTS_AVAILABILITY_TOPIC

/**
 * Whether Security Hotspots are possible in the project, as told by the backend for each of its configuration scopes.
 */
@Service(Service.Level.PROJECT)
class HotspotsAvailability(private val project: Project) {

    private val availabilityByScopeId = mutableMapOf<String, Boolean>()

    fun setAvailable(configScopeId: String, available: Boolean) = update { availabilityByScopeId[configScopeId] = available }

    /**
     * The backend does not tell when a scope is removed, so a removed module must not keep counting.
     */
    fun removeScope(configScopeId: String) = update { availabilityByScopeId.remove(configScopeId) }

    fun clear() = update { availabilityByScopeId.clear() }

    private fun update(change: () -> Unit) {
        val (wasAvailable, isAvailable) = synchronized(availabilityByScopeId) {
            val wasAvailable = isAvailable()
            change()
            wasAvailable to isAvailable()
        }
        if (isAvailable != wasAvailable && !project.isDisposed) {
            project.messageBus.syncPublisher(HOTSPOTS_AVAILABILITY_TOPIC).hotspotsAvailabilityChanged(isAvailable)
        }
    }

    /**
     * True until the backend tells otherwise, then as long as one scope of the project can have hotspots.
     */
    fun isAvailable(): Boolean = synchronized(availabilityByScopeId) {
        availabilityByScopeId.isEmpty() || availabilityByScopeId.containsValue(true)
    }

    /**
     * A scope the backend did not tell about yet follows the project, as the views do.
     */
    fun isAvailable(configScopeId: String): Boolean = synchronized(availabilityByScopeId) {
        availabilityByScopeId[configScopeId] ?: isAvailable()
    }

}
