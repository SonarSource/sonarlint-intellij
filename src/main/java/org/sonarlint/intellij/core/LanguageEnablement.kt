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

import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.Settings.getGlobalSettings
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

object LanguageEnablement {

    fun setEnabled(language: Language, enabled: Boolean) {
        val next = current().toMutableSet()
        if (enabled) {
            next.add(language)
        } else {
            next.remove(language)
        }
        persist(next)
    }

    /**
     * Languages the user has selected. A missing selection enables the languages that are on by default.
     */
    fun current(): Set<Language> {
        val settings = getGlobalSettings()
        val selected = if (settings.isEnabledLanguagesCustomized) {
            settings.enabledLanguages
        } else {
            EnabledLanguages.defaultEnabledLanguages()
        }
        return selected.intersect(EnabledLanguages.supportedLanguagesInStandaloneMode)
    }

    /**
     * Keeps only the languages that standalone mode supports in this IDE, so that the saved selection and the live
     * selection sent to SLCORE match what SLCORE receives at the next startup.
     */
    private fun persist(languages: Set<Language>) {
        val supported = languages.intersect(EnabledLanguages.supportedLanguagesInStandaloneMode)
        getGlobalSettings().enabledLanguages = supported
        getService(BackendService::class.java).setEnabledLanguages(supported)
    }
}
