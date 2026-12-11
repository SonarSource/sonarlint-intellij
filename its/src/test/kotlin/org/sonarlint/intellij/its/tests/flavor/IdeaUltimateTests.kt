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
package org.sonarlint.intellij.its.tests.flavor

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIf
import org.sonarlint.intellij.its.BaseUiTest
import org.sonarlint.intellij.its.tests.domain.CurrentFileTabTests.Companion.verifyCurrentFileTabContainsMessages
import org.sonarlint.intellij.its.utils.LanguageUtils.enableLanguages
import org.sonarlint.intellij.its.utils.OpeningUtils.openExistingProject
import org.sonarlint.intellij.its.utils.OpeningUtils.openFile


@Tag("Standalone")
@EnabledIf("isIntelliJIdea")
class IdeaUltimateTests : BaseUiTest() {

    @Test
    fun should_analyze_iac() = uiTest {
        enableLanguages("YAML", "CLOUDFORMATION", "DOCKER", "KUBERNETES", "TERRAFORM")
        openExistingProject("sample-iac")

        openFile("file.yaml")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Change this code to disable support of older TLS versions."
        )

        openFile("Dockerfile")
        verifyCurrentFileTabContainsMessages(
            "Found 2 issues",
            "The \"ubuntu\" image runs with \"root\" as the default user. Make sure it is safe here.",
            "Replace \"from\" with upper case format \"FROM\"."
        )

        openFile("kubernetes.yaml")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Replace this wildcard with a clear list of allowed resources."
        )

        openFile("file.tf")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Change this code to disable support of older TLS versions."
        )
    }

    @Test
    fun should_analyze_kotlin() = uiTest {
        openExistingProject("sample-kotlin")

        openFile("file.kt")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Make this interface functional or replace it with a function type."
        )
    }

    @Test
    fun should_analyze_xml() = uiTest {
        enableLanguages("XML")
        openExistingProject("sample-xml")

        openFile("file.xml")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Take the required action to fix the issue indicated by this \"FIXME\" comment."
        )
    }

    @EnabledIf("isWebStorm")
    @Test
    fun should_analyze_js_ts_css_html() = uiTest {
        enableLanguages("JS", "TS", "CSS", "HTML")
        openExistingProject("sample-js-ts-css-html")

        openFile("file.js")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Correct one of the identical sub-expressions on both sides of operator \"&&\""
        )

        openFile("file2.ts")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Replace \"var\" with \"let\" or \"const\", which are scoped to the block that declares them."
        )

        openFile("file3.css")
        verifyCurrentFileTabContainsMessages(
            "Found 1 issue",
            "Empty block"
        )

        openFile("file4.html")
        verifyCurrentFileTabContainsMessages(
            "Found 2 issues",
            "\"tabIndex\" should only be declared on interactive elements.",
            "Avoid using positive values for the \"tabIndex\" attribute."
        )
    }

}
