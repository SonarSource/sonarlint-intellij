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

import java.util.EnumSet
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.Settings.getGlobalSettings
import org.sonarlint.intellij.config.global.SonarLintGlobalSettings
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

/**
 * Single owner of the languages enabled in standalone mode.
 *
 * Rule for reading, see [selection]:
 * - no saved names ([SonarLintGlobalSettings.getEnabledLanguageNames] is `null`) means the user never chose: the
 *   languages enabled by default in this IDE apply, and keep following the defaults of future versions;
 * - saved names are an explicit choice, even when they match the defaults or are empty. Unknown names are ignored;
 * - the result is always limited to the languages that standalone mode supports in this IDE.
 *
 * Rule for writing, see [select]: every writer (settings panel, accepted suggestion, ...) goes through [select]. It saves
 * the selection as an explicit list only when it differs from the current one, so saving settings without changing the
 * languages keeps following the defaults. Nothing goes back to `null` once the user has chosen.
 */
object LanguageEnablement {

    /** The languages enabled in the saved global settings. */
    fun current(): Set<Language> = selection(getGlobalSettings())

    fun selection(settings: SonarLintGlobalSettings): Set<Language> {
        val names = settings.enabledLanguageNames ?: return EnabledLanguages.defaultEnabledLanguages()
        val languages = EnumSet.noneOf(Language::class.java)
        names.mapNotNullTo(languages) { name -> Language.entries.firstOrNull { it.name == name } }
        languages.retainAll(EnabledLanguages.supportedLanguagesInStandaloneMode)
        return languages
    }

    /**
     * Writes [languages], limited to the ones standalone mode supports, into [settings].
     *
     * @return false when this is already the selection, in which case [settings] are left untouched
     */
    fun select(settings: SonarLintGlobalSettings, languages: Set<Language>): Boolean {
        val supported = languages.intersect(EnabledLanguages.supportedLanguagesInStandaloneMode)
        if (supported == selection(settings)) {
            return false
        }
        settings.enabledLanguageNames = supported.map { it.name }.sorted()
        return true
    }

    /** Turns [languages] on or off in the saved global settings and tells SLCORE about the resulting selection. */
    fun setEnabled(languages: Set<Language>, enabled: Boolean) {
        val next = current().toMutableSet()
        if (enabled) {
            next.addAll(languages)
        } else {
            next.removeAll(languages)
        }
        select(getGlobalSettings(), next)
        getService(BackendService::class.java).setEnabledLanguages(current())
    }
}
