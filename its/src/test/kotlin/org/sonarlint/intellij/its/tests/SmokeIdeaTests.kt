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
package org.sonarlint.intellij.its.tests

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIf
import org.junit.jupiter.api.fail
import org.sonarlint.intellij.its.BaseUiTest
import org.sonarlint.intellij.its.tests.domain.CurrentFileTabTests.Companion.verifyCurrentFileTabContainsMessages
import org.sonarlint.intellij.its.utils.OpeningUtils.openExistingProject
import org.sonarlint.intellij.its.utils.OpeningUtils.openFile

@Tag("SmokeIdea")
@EnabledIf("isIntelliJIdea")
class SmokeIdeaTests : BaseUiTest() {

    @Test
    fun should_find_issue_in_java_file() = uiTest {
        waitForJavaAnalyzer()
        openExistingProject("sli-java-issues")
        openFile("src/main/java/foo/Foo.java", "Foo.java")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Remove this empty class, write its code or make it an \"interface\"."
        )
    }

    /**
     * Java is enabled by default in IntelliJ IDEA. Wait until its analyzer is loaded before the test opens a Java file.
     */
    private fun waitForJavaAnalyzer() {
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            if (remoteRobot.callJs<String>(JAVA_ANALYZER_STATE) == "active") {
                return
            }
            Thread.sleep(500)
        }
        fail("Java analyzer was not active before the smoke test opened a Java file")
    }

    private companion object {
        private const val PLUGIN_LOADER = """
            var plugin = com.intellij.ide.plugins.PluginManagerCore.getPlugin(com.intellij.openapi.extensions.PluginId.getId("org.sonarlint.idea"));
            var loader = plugin.getPluginClassLoader();
        """

        private val JAVA_ANALYZER_STATE = """
            $PLUGIN_LOADER
            var state = "pending";
            try {
                var backendClass = loader.loadClass("org.sonarlint.intellij.core.BackendService");
                var backend = com.intellij.openapi.application.ApplicationManager.getApplication().getService(backendClass);
                var future = backendClass.getMethod("getStandalonePluginStatuses").invoke(backend);
                var response = future.get(15, java.util.concurrent.TimeUnit.SECONDS);
                var statuses = response.getPluginStatuses().iterator();
                while (statuses.hasNext()) {
                    var status = statuses.next();
                    var language = status.getLanguage();
                    if (language != null && String(language.name()) === "JAVA") {
                        var name = String(status.getState().name());
                        if (name === "ACTIVE" || name === "SYNCED") {
                            state = "active";
                        }
                    }
                }
            } catch (error) {
                state = "pending";
            }
            state;
        """
    }
}
