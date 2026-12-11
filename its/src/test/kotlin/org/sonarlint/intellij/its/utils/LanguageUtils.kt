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
package org.sonarlint.intellij.its.utils

import com.intellij.remoterobot.RemoteRobot
import com.intellij.remoterobot.utils.waitFor
import java.time.Duration
import org.junit.jupiter.api.fail

/**
 * Only the languages of the IDE are enabled by default in standalone mode. Tests analyzing another language enable it first,
 * through the plugin API, and wait until the backend has loaded its analyzer. Languages are named like the protocol enum (`XML`).
 */
object LanguageUtils {

    private val ACTIVE_STATES = setOf("ACTIVE", "SYNCED")

    // The analyzer is still on its way: it is downloaded or loaded after the language is turned on
    private val PENDING_STATES = setOf("DOWNLOADING", "DISABLED", "MISSING")

    private const val PLUGIN_LOADER = """
        var plugin = com.intellij.ide.plugins.PluginManagerCore.getPlugin(com.intellij.openapi.extensions.PluginId.getId("org.sonarlint.idea"));
        var loader = plugin.getPluginClassLoader();
    """

    fun RemoteRobot.enableLanguages(vararg languages: String) {
        // A failure here is not caught: the test fails on the real error
        runJs(
            """
            $PLUGIN_LOADER
            var languageClass = loader.loadClass("org.sonarsource.sonarlint.core.rpc.protocol.common.Language");
            var languages = new java.util.HashSet();
            ${languages.joinToString("\n") { "languages.add(java.lang.Enum.valueOf(languageClass, \"$it\"));" }}
            var enablement = loader.loadClass("org.sonarlint.intellij.core.LanguageEnablement").getField("INSTANCE").get(null);
            enablement.getClass().getMethod("enable", java.lang.Class.forName("java.util.Set")).invoke(enablement, languages);
            """
        )
        waitForLanguages(*languages)
    }

    /** Fails as soon as an analyzer is failed, or its state cannot be read, instead of waiting for the timeout. */
    fun RemoteRobot.waitForLanguages(vararg languages: String, timeout: Duration = Duration.ofMinutes(1)) {
        languages.forEach { language ->
            var state = "not read yet"
            waitFor(timeout, Duration.ofSeconds(1), errorMessageSupplier = { "The $language analyzer is not active, last state: $state" }) {
                state = callJs<String>(languageState(language))
                state !in PENDING_STATES
            }
            if (state !in ACTIVE_STATES) {
                fail("The $language analyzer is not active, state: $state")
            }
        }
    }

    private fun languageState(language: String) = """
        $PLUGIN_LOADER
        var state = "MISSING";
        try {
            var backendClass = loader.loadClass("org.sonarlint.intellij.core.BackendService");
            var backend = com.intellij.openapi.application.ApplicationManager.getApplication().getService(backendClass);
            var future = backendClass.getMethod("getStandalonePluginStatuses").invoke(backend);
            var statuses = future.get(15, java.util.concurrent.TimeUnit.SECONDS).getPluginStatuses().iterator();
            while (statuses.hasNext()) {
                var status = statuses.next();
                if (status.getLanguage() != null && String(status.getLanguage().name()) === "$language") {
                    state = String(status.getState().name());
                }
            }
        } catch (error) {
            state = "ERROR: " + error;
        }
        state;
    """
}
