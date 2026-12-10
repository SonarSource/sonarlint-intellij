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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintLightTests

/**
 * The plugin only ships the analyzers that cannot be downloaded on demand. Any other JAR in its plugins directory
 * would be loaded by SLOOP whatever the enabled languages.
 */
class EnabledLanguagesEmbeddedPluginsTests : AbstractSonarLintLightTests() {

    @Test
    fun should_only_embed_the_java_and_omnisharp_analyzers() {
        val jarNames = EnabledLanguages.findEmbeddedPlugins().map { it.fileName.toString() }

        assertThat(jarNames).hasSize(2)
        assertThat(jarNames).anyMatch { it.matches(Regex("sonar-java-plugin-.*\\.jar")) }
        assertThat(jarNames).anyMatch { it.matches(Regex("sonarlint-omnisharp-plugin-.*\\.jar")) }
    }

    @Test
    fun should_only_use_the_omnisharp_analyzer_in_connected_mode() {
        val plugins = EnabledLanguages.getEmbeddedPluginsForConnectedMode()

        assertThat(plugins).containsOnlyKeys("omnisharp")
        assertThat(plugins["omnisharp"]!!.fileName.toString()).matches("sonarlint-omnisharp-plugin-.*\\.jar")
    }
}
