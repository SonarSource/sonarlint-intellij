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
package org.sonarlint.intellij

import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility
import org.sonarlint.intellij.analysis.AnalysisReadinessCache
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.config.Settings.getGlobalSettings
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.core.LanguageEnablement
import org.sonarsource.sonarlint.core.rpc.protocol.backend.plugin.PluginStateDto
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

/**
 * Turns languages on through the production selection API and waits until the backend has loaded them.
 * A null selection would enable every supported language; these tests enable only the languages they analyze.
 */
fun enableLanguagesForAnalysis(project: Project, module: Module, languages: Set<Language>) {
    val next = LanguageEnablement.current().toMutableSet()
    next.addAll(languages)
    // One update, so a later selection cannot overtake an earlier one on the backend.
    getGlobalSettings().enabledLanguages = next
    getService(BackendService::class.java).setEnabledLanguages(next)
    Awaitility.await().atMost(60, TimeUnit.SECONDS).untilAsserted {
        val statuses = getService(BackendService::class.java).getStandalonePluginStatuses().get(20, TimeUnit.SECONDS)
        val stateByLanguage = statuses.pluginStatuses.associate { it.language to it.state }
        assertThat(languages).allSatisfy { language ->
            assertThat(stateByLanguage[language]).isIn(PluginStateDto.ACTIVE, PluginStateDto.SYNCED)
        }
    }
    Awaitility.await().atMost(60, TimeUnit.SECONDS).untilAsserted {
        val readiness = getService(project, AnalysisReadinessCache::class.java)
        assertThat(readiness.isModuleReady(module)).isTrue()
        assertThat(readiness.isProjectReady).isTrue()
    }
}
