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

import com.intellij.ide.plugins.PluginManager
import com.intellij.openapi.extensions.PluginId
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.EnumSet
import org.sonarlint.intellij.SonarLintPlugin
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.util.GlobalLogOutput
import org.sonarsource.sonarlint.core.client.utils.ClientLogOutput
import org.sonarsource.sonarlint.core.commons.api.SonarLanguage
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

private const val JUPYTER_PLUGIN_ID = "intellij.jupyter"
private const val DATABASE_PLUGIN_ID = "com.intellij.database"
private const val JAVA_MODULE_ID = "com.intellij.modules.java"
private const val GO_PLUGIN_ID = "org.jetbrains.plugins.go"
private const val CLION_MODULE_ID = "com.intellij.modules.clion"
private const val RIDER_MODULE_ID = "com.intellij.modules.rider"
private const val PHP_PLUGIN_ID = "com.jetbrains.php"
private const val PYTHON_MODULE_ID = "com.intellij.modules.python"
private const val JAVASCRIPT_MODULE_ID = "com.intellij.modules.javascript"
private const val RUBY_MODULE_ID = "com.intellij.modules.ruby"

object EnabledLanguages {
    private val ENABLED_LANGUAGES_IN_STANDALONE_MODE_IN_IDEA: Set<Language> = EnumSet.of(
        Language.HTML,
        Language.XML,
        Language.JS,
        Language.CSS,
        Language.KOTLIN,
        Language.PHP,
        Language.PYTHON,
        Language.RUBY,
        Language.SECRETS,
        Language.TEXT,
        Language.TS,
        Language.YAML,
        Language.CLOUDFORMATION,
        Language.DOCKER,
        Language.KUBERNETES,
        Language.TERRAFORM
    )
    private val EMBEDDED_PLUGINS_TO_USE_IN_CONNECTED_MODE = listOf(
        EmbeddedPlugin(Language.HTML, "HTML", "sonar-html-plugin-*.jar"),
        EmbeddedPlugin(Language.JS, "JavaScript/TypeScript", "sonar-javascript-plugin-*.jar"),
        EmbeddedPlugin(Language.KOTLIN, "Kotlin", "sonar-kotlin-plugin-*.jar"),
        EmbeddedPlugin(Language.RUBY, "Ruby", "sonar-ruby-plugin-*.jar"),
        EmbeddedPlugin(Language.XML, "XML", "sonar-xml-plugin-*.jar"),
        EmbeddedPlugin(Language.SECRETS, "Secrets detection", "sonar-text-plugin-*.jar"),
        EmbeddedPlugin(Language.GO, "Go", "sonar-go-plugin-*.jar"),
        EmbeddedPlugin(SonarLanguage.valueOf(Language.CLOUDFORMATION.name).plugin.key, "IaC", "sonar-iac-plugin-*.jar")
    )

    @JvmStatic
    fun getEmbeddedPluginsForConnectedMode(): Map<String, Path> {
        val embeddedPlugins = mutableMapOf<String, Path>()
        EMBEDDED_PLUGINS_TO_USE_IN_CONNECTED_MODE.forEach {
            findEmbeddedPlugin(getPluginsDir(), it)?.let { pluginPath ->
                embeddedPlugins[it.pluginKey] = pluginPath
            }
        }
        findEmbeddedPlugin(getPluginsDir(), "sonarlint-omnisharp-plugin-*.jar", "OmniSharp")?.let {
            embeddedPlugins.put("omnisharp", it)
        }
        return embeddedPlugins
    }

    @JvmStatic
    val supportedLanguagesInStandaloneMode: Set<Language>
        get() = supportedLanguagesInStandaloneMode(::isIdeModuleEnabled)

    private fun supportedLanguagesInStandaloneMode(isModuleEnabled: (String) -> Boolean): Set<Language> {
        return when {
            isModuleEnabled(CLION_MODULE_ID) -> {
                EnumSet.of(Language.C, Language.CPP, Language.SECRETS, Language.TEXT, Language.PYTHON)
            }

            isModuleEnabled(RIDER_MODULE_ID) -> {
                EnumSet.of(Language.CS, Language.SECRETS, Language.TEXT, Language.HTML, Language.CSS, Language.JS, Language.TS)
            }

            else -> {
                // all other IDEs
                val enabledLanguages = EnumSet.copyOf(ENABLED_LANGUAGES_IN_STANDALONE_MODE_IN_IDEA)
                if (isModuleEnabled(JAVA_MODULE_ID)) {
                    enabledLanguages.add(Language.JAVA)
                }
                if (isModuleEnabled(GO_PLUGIN_ID)) {
                    enabledLanguages.add(Language.GO)
                }
                if (isModuleEnabled(JUPYTER_PLUGIN_ID)) {
                    enabledLanguages.add(Language.IPYTHON)
                }
                enabledLanguages
            }
        }
    }

    @JvmStatic
    val extraEnabledLanguagesInConnectedMode: Set<Language>
        get() {
            val extraEnabledLanguages = EnumSet.of(Language.ANSIBLE, Language.GITHUBACTIONS, Language.SHELL, Language.AZUREPIPELINES)

            return when {
                isIdeModuleEnabled(RIDER_MODULE_ID) -> {
                    extraEnabledLanguages
                }

                else -> {
                    if (isIdeModuleEnabled(DATABASE_PLUGIN_ID)) {
                        extraEnabledLanguages.add(Language.PLSQL)
                    }
                    if (!isClionEnabled()) {
                        // all other IDEs
                        extraEnabledLanguages.addAll(EnumSet.of(Language.SCALA, Language.SWIFT))
                    }

                    extraEnabledLanguages
                }
            }
        }

    @JvmStatic
    @Throws(IOException::class)
    fun findEmbeddedPlugins(): Set<Path> {
        val plugins = getPluginsUrls(getPluginsDir()).toMutableSet()
        return plugins
    }

    private fun getPluginsDir(): Path {
        val plugin = getService(SonarLintPlugin::class.java)
        return plugin.path.resolve("plugins")
    }

    private fun findEmbeddedPlugin(pluginsDir: Path, embeddedPlugin: EmbeddedPlugin): Path? {
        return findEmbeddedPlugin(pluginsDir, embeddedPlugin.jarFilePattern, embeddedPlugin.name)
    }

    private fun findEmbeddedPlugin(pluginsDir: Path, jarFilePattern: String, pluginName: String): Path? {
        return try {
            val pluginsPaths = findFilesInDir(pluginsDir, jarFilePattern, "Found $pluginName plugin: ")
            check(pluginsPaths.size <= 1) { "Multiple plugins found" }
            if (pluginsPaths.size == 1) pluginsPaths.first() else null
        } catch (e: Exception) {
            throw IllegalStateException(e)
        }
    }

    @Throws(IOException::class)
    private fun getPluginsUrls(pluginsDir: Path): Set<Path> {
        return findFilesInDir(pluginsDir, "*.jar", "Found plugin: ")
    }

    @Throws(IOException::class)
    private fun findFilesInDir(pluginsDir: Path, pattern: String, logPrefix: String): Set<Path> {
        val pluginsPaths = HashSet<Path>()
        if (Files.isDirectory(pluginsDir)) {
            Files.newDirectoryStream(pluginsDir, pattern).use { directoryStream ->
                val globalLogOutput = getService(GlobalLogOutput::class.java)
                for (path in directoryStream) {
                    globalLogOutput.log(logPrefix + path.fileName.toString(), ClientLogOutput.Level.DEBUG)
                    pluginsPaths.add(path)
                }
            }
        }
        return pluginsPaths
    }

    private class EmbeddedPlugin(val pluginKey: String, val name: String, val jarFilePattern: String) {
        constructor(language: Language, name: String, jarFilePattern: String) : this(SonarLanguage.valueOf(language.name).plugin.key, name, jarFilePattern)
    }

    /**
     * Languages enabled when the user has never chosen. The user can turn these off later.
     *
     * Only the analyzers of these languages are downloaded, so the defaults stay small on purpose: Secrets and Text,
     * plus the languages of the IDE itself. All other languages (for example XML, CSS, YAML, Docker, CloudFormation,
     * Kubernetes or Terraform, and Kotlin outside IntelliJ IDEA) stay off until the user enables them. This also applies
     * to existing installs that never customized the selection, even though earlier versions analyzed every supported
     * language: they move to these defaults on upgrade, by design.
     */
    @JvmStatic
    fun defaultEnabledLanguages(): Set<Language> = defaultEnabledLanguages(::isIdeModuleEnabled)

    /**
     * @param isModuleEnabled tells whether the IDE module or plugin with the given ID is enabled
     */
    internal fun defaultEnabledLanguages(isModuleEnabled: (String) -> Boolean): Set<Language> {
        val enabled = languagesEnabledByDefault(isModuleEnabled)
        enabled.retainAll(supportedLanguagesInStandaloneMode(isModuleEnabled))
        return enabled
    }

    /**
     * Secrets and Text are included everywhere. IntelliJ IDEA (the IDE with the Java module) adds exactly Java and
     * Kotlin, even when plugins bring the modules of other languages (e.g. JavaScript, Python or PHP in Ultimate).
     * Any other IDE adds the languages of the modules that make that IDE: C and C++ in CLion, C# in Rider, Python in
     * PyCharm, PHP in PhpStorm, JavaScript, TypeScript and HTML in WebStorm, Ruby in RubyMine and Go in GoLand.
     */
    private fun languagesEnabledByDefault(isModuleEnabled: (String) -> Boolean): MutableSet<Language> {
        val defaults = EnumSet.of(Language.SECRETS, Language.TEXT)
        if (isModuleEnabled(JAVA_MODULE_ID)) {
            defaults.add(Language.JAVA)
            defaults.add(Language.KOTLIN)
            return defaults
        }
        if (isModuleEnabled(CLION_MODULE_ID)) {
            defaults.add(Language.C)
            defaults.add(Language.CPP)
        }
        if (isModuleEnabled(RIDER_MODULE_ID)) {
            defaults.add(Language.CS)
        }
        if (isModuleEnabled(PHP_PLUGIN_ID)) {
            defaults.add(Language.PHP)
        }
        if (isModuleEnabled(PYTHON_MODULE_ID)) {
            defaults.add(Language.PYTHON)
        }
        if (isModuleEnabled(JAVASCRIPT_MODULE_ID)) {
            defaults.add(Language.JS)
            defaults.add(Language.TS)
            defaults.add(Language.HTML)
        }
        if (isModuleEnabled(RUBY_MODULE_ID)) {
            defaults.add(Language.RUBY)
        }
        if (isModuleEnabled(GO_PLUGIN_ID)) {
            defaults.add(Language.GO)
        }
        return defaults
    }

    @JvmStatic
    fun isClionEnabled() = isIdeModuleEnabled(CLION_MODULE_ID)

    private fun isIdeModuleEnabled(pluginId: String) =
        PluginManager.getInstance().findEnabledPlugin(PluginId.getId(pluginId)) != null
}
