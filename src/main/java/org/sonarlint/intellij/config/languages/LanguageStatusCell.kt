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

import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto

internal enum class PendingLanguageChange(val suffix: String) {
    WILL_ENABLE("(will be enabled)"),
    WILL_DISABLE("(will be disabled)"),
}

internal sealed interface LanguageStatusCell {
    val label: String

    /** The whole row is unavailable in standalone mode: the label uses the disabled-text grey and has no state. */
    data class Muted(override val label: String) : LanguageStatusCell

    data class Status(
        val state: PluginStateDto,
        override val label: String = state.label,
        val pendingChange: PendingLanguageChange? = null,
        /** Whether the cell offers to download the analyzer again. */
        val retry: Boolean = false,
    ) : LanguageStatusCell
}
