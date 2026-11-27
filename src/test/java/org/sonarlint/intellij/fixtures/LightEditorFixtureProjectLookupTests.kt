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
package org.sonarlint.intellij.fixtures

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.roots.ProjectFileIndex
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class LightEditorFixtureProjectLookupTests : AbstractLightTests() {
    @Test
    fun `opening an editor does not resolve project ownership on the EDT`() {
        val file = myFixture.addFileToProject("lookup.txt", "hello").virtualFile
        val guard = SlowOperationGuard.current()
        FileEditorManager.getInstance(project).openFile(file, false)
        assertThat(guard.reports().map { it.stackTraceToString() })
            .noneMatch { it.contains("PsiDocumentManagerImpl.assertFileIsFromCorrectProject") }
        val directLookup = assertThrows<AssertionError> {
            ProjectFileIndex.getInstance(project).isInContent(file)
        }
        assertThat(directLookup.stackTraceToString())
            .contains("Slow operations are prohibited on EDT", "WorkspaceFileIndexDataImpl.ensureIsUpToDate")
        guard.acknowledge { it.stackTraceToString().contains("WorkspaceFileIndexDataImpl.ensureIsUpToDate") }
    }
}
