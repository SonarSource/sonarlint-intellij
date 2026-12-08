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

import com.intellij.util.messages.Topic
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStatusDto

/**
 * Published only on the bus that sends it. The application bus would otherwise rebroadcast onto every project bus,
 * and a second publish on the project bus would deliver the same event twice.
 * Standalone updates use a null scope on the application bus, which is what the settings dialog listens to.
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
