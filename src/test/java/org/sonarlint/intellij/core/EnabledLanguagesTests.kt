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
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class EnabledLanguagesTests {

    @Test
    fun should_enable_secrets_text_java_and_kotlin_by_default_in_intellij_idea() {
        val defaults = defaultsWith(JAVA_MODULE)

        assertThat(defaults).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.JAVA, Language.KOTLIN)
    }

    @Test
    fun should_not_enable_the_languages_of_other_plugins_by_default_in_intellij_idea() {
        val defaults = defaultsWith(JAVA_MODULE, JAVASCRIPT_MODULE, PYTHON_MODULE, PHP_PLUGIN, RUBY_MODULE, GO_PLUGIN)

        assertThat(defaults).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.JAVA, Language.KOTLIN)
    }

    @Test
    fun should_enable_c_and_cpp_by_default_in_clion() {
        assertThat(defaultsWith(CLION_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.C, Language.CPP)
    }

    @Test
    fun should_enable_cs_by_default_in_rider() {
        assertThat(defaultsWith(RIDER_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.CS)
    }

    @Test
    fun should_enable_python_by_default_in_pycharm() {
        assertThat(defaultsWith(PYTHON_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.PYTHON)
    }

    @Test
    fun should_enable_php_by_default_in_phpstorm() {
        assertThat(defaultsWith(PHP_PLUGIN)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.PHP)
    }

    @Test
    fun should_enable_js_ts_and_html_by_default_in_webstorm() {
        assertThat(defaultsWith(JAVASCRIPT_MODULE))
            .containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.JS, Language.TS, Language.HTML)
    }

    @Test
    fun should_enable_ruby_by_default_in_rubymine() {
        assertThat(defaultsWith(RUBY_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.RUBY)
    }

    @Test
    fun should_enable_go_by_default_in_goland() {
        assertThat(defaultsWith(GO_PLUGIN)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.GO)
    }

    @Test
    fun should_only_enable_c_and_cpp_in_clion_even_though_it_bundles_python() {
        assertThat(defaultsWith(CLION_MODULE, PYTHON_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.C, Language.CPP)
    }

    @Test
    fun should_only_enable_cs_in_rider_even_though_it_bundles_javascript() {
        assertThat(defaultsWith(RIDER_MODULE, JAVASCRIPT_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.CS)
    }

    @Test
    fun should_only_enable_php_in_phpstorm_even_though_it_bundles_javascript() {
        assertThat(defaultsWith(PHP_PLUGIN, JAVASCRIPT_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.PHP)
    }

    @Test
    fun should_only_enable_python_in_pycharm_even_though_it_bundles_javascript() {
        assertThat(defaultsWith(PYTHON_MODULE, JAVASCRIPT_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.PYTHON)
    }

    @Test
    fun should_only_enable_ruby_in_rubymine_even_though_it_bundles_javascript() {
        assertThat(defaultsWith(RUBY_MODULE, JAVASCRIPT_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.RUBY)
    }

    @Test
    fun should_only_enable_go_in_goland_even_though_it_bundles_javascript() {
        assertThat(defaultsWith(GO_PLUGIN, JAVASCRIPT_MODULE)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.GO)
    }

    @Test
    fun should_only_enable_secrets_and_text_by_default_in_other_ides() {
        assertThat(defaultsWith()).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT)
    }

    @Test
    fun should_not_enable_by_default_a_language_that_standalone_mode_does_not_support_in_the_ide() {
        // Standalone mode in Rider does not support PHP.
        assertThat(defaultsWith(RIDER_MODULE, PHP_PLUGIN)).containsExactlyInAnyOrder(Language.SECRETS, Language.TEXT, Language.CS)
    }

    @Test
    fun should_not_enable_xml_css_yaml_or_iac_by_default() {
        val allModules = defaultsWith(JAVA_MODULE, JAVASCRIPT_MODULE, PYTHON_MODULE, PHP_PLUGIN, RUBY_MODULE, GO_PLUGIN)

        assertThat(allModules).doesNotContain(
            Language.XML, Language.CSS, Language.YAML, Language.DOCKER, Language.CLOUDFORMATION, Language.KUBERNETES, Language.TERRAFORM
        )
    }

    private fun defaultsWith(vararg enabledModules: String): Set<Language> {
        val enabled = enabledModules.toSet()
        return EnabledLanguages.defaultEnabledLanguages { it in enabled }
    }

    private companion object {
        const val JAVA_MODULE = "com.intellij.modules.java"
        const val CLION_MODULE = "com.intellij.modules.clion"
        const val RIDER_MODULE = "com.intellij.modules.rider"
        const val PHP_PLUGIN = "com.jetbrains.php"
        const val PYTHON_MODULE = "com.intellij.modules.python"
        const val JAVASCRIPT_MODULE = "com.intellij.modules.javascript"
        const val RUBY_MODULE = "com.intellij.modules.ruby"
        const val GO_PLUGIN = "org.jetbrains.plugins.go"
    }
}
