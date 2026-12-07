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
package org.sonarlint.intellij.ui.findings

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.sonarlint.intellij.AbstractSonarLintUILightTests
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language

class FindingsTabAnalysisLightTests : AbstractSonarLintUILightTests() {

    @BeforeEach
    fun waitForReady() {
        waitUntilAnalysisReady()
        enableLanguagesForAnalysis(setOf(Language.JAVA))
    }

    @Test
    fun should_show_findings_and_traffic_light_after_toolbar_analyze_action() {
        // Java stays embedded. The XML analyzer no longer ships in the IDE.
        val file = openGeneratedFile("src/Empty.java", "public class Empty {\n}\n")

        awaitUntilAsserted {
            assertThat(trafficLightPageFor(file).issueCountLabelText).isNull()
            assertThat(mainToolWindow.findings.toolbar.isVisible).isTrue()
            assertThat(mainToolWindow.findings.toolbar.analyzeCurrentFileButton.isEnabled).isTrue()
        }
        mainToolWindow.findings.toolbar.analyzeCurrentFileButton.click()

        awaitUntilAsserted {
            val issues = mainToolWindow.findings.issues
            assertThat(issues.map { it.ruleKey }).contains("java:S2094")
            val summary = if (issues.size == 1) "1 Issue" else "${issues.size} Issues"
            assertThat(mainToolWindow.findings.issuesSummaryButtonText).isEqualTo(summary)
            assertThat(trafficLightPageFor(file).issueCountLabelText).isEqualTo(issues.size.toString())
        }
    }
}
