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

import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto

internal enum class PendingLanguageChange(val suffix: String) {
    WILL_ENABLE("(will be enabled)"),
    WILL_DISABLE("(will be disabled)"),
}

internal data class LanguageStatusCell(
    val state: PluginStateDto,
    val pendingChange: PendingLanguageChange? = null,
    val label: String? = null,
    val retry: Boolean = false,
    /** The whole row is unavailable in standalone mode and uses the disabled-text grey. */
    val muted: Boolean = false,
)
