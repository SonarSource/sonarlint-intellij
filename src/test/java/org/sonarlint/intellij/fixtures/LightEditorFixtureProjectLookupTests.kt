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
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.RunAll
import com.intellij.util.SlowOperations
import com.intellij.util.ui.EDT
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito

class LightEditorFixtureProjectLookupTests : AbstractLightTests() {
    @Test
    fun `opening an editor does not resolve project ownership on the EDT`() {
        val file = myFixture.addFileToProject("lookup.txt", "hello").virtualFile
        EdtSlowOperationProbe().use { probe ->
            FileEditorManager.getInstance(project).openFile(file, false)
            assertThat(probe.reports().map { it.stackTraceToString() })
                .noneMatch { it.contains("PsiDocumentManagerImpl.assertFileIsFromCorrectProject") }
            val directLookup = assertThrows<AssertionError> {
                ProjectFileIndex.getInstance(project).isInContent(file)
            }
            assertThat(directLookup.stackTraceToString())
                .contains("Slow operations are prohibited on EDT", "WorkspaceFileIndexDataImpl.ensureIsUpToDate")
        }
    }
}

/**
 * Turns on IntelliJ 2024.2 EDT slow-operation checks for one test. Unit-test mode ignores the registry, so the
 * platform bypass is replaced on the EDT. Fixture stacks other than project ownership stay out of the assertion.
 */
private class EdtSlowOperationProbe : AutoCloseable {
    private val reports = ConcurrentLinkedQueue<Throwable>()
    private val logger = Logger.getLogger("#${SlowOperations::class.java.name}")
    private val originalLevel = logger.level
    private val registryOverrides = Disposer.newDisposable("Light editor fixture slow operation probe")
    private val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            if (record.message?.startsWith("Slow operations are prohibited on EDT.") == true) {
                reports.add(record.thrown ?: AssertionError(record.message))
            }
        }

        override fun flush() = Unit
        override fun close() = Unit
    }
    private val bypass = run {
        EDT.assertIsEdt()
        Mockito.mockStatic(
            SlowOperations::class.java,
            Mockito.withSettings().stubOnly().defaultAnswer { invocation ->
                if (invocation.method.name == "assertSlowOperationsAreAllowed" && isUnrelatedFixtureStack()) {
                    null
                } else {
                    invocation.callRealMethod()
                }
            },
        )
    }

    init {
        bypass.`when`<Boolean>(SlowOperations::isAlwaysAllowed).thenReturn(false)
        Registry.get("ide.slow.operations.assertion").setValue(true, registryOverrides)
        Registry.get("ide.slow.operations.assertion.other").setValue(true, registryOverrides)
        if (!logger.isLoggable(Level.INFO)) {
            logger.level = Level.INFO
        }
        logger.addHandler(handler)
    }

    fun reports(): List<Throwable> = reports.toList()

    override fun close() {
        RunAll.runAll(
            { bypass.close() },
            { Disposer.dispose(registryOverrides) },
            {
                logger.removeHandler(handler)
                logger.level = originalLevel
            },
        )
    }

    private fun isUnrelatedFixtureStack(): Boolean {
        val stack = Thread.currentThread().stackTrace
        fun contains(owner: String, method: String) = stack.any { it.className == owner && it.methodName == method }
        if (!contains("com.intellij.workspaceModel.core.fileIndex.impl.WorkspaceFileIndexDataImpl", "ensureIsUpToDate")) {
            return false
        }
        // The ownership lookup this test guards also runs from the editor daemon listener. Never treat that stack as unrelated.
        if (contains("com.intellij.psi.impl.PsiDocumentManagerImpl", "assertFileIsFromCorrectProject")) {
            return false
        }
        val opensEditor = contains("com.intellij.openapi.fileEditor.impl.TestEditorManagerImpl", "doOpenTextEditor")
        val daemonListener = contains("com.intellij.codeInsight.daemon.impl.DaemonListeners\$4", "editorCreated")
        val cacheCleanup = contains("com.intellij.testFramework.common.TestApplicationKt", "cleanupApplicationCaches") &&
            contains("com.intellij.util.indexing.events.ChangedFilesCollector", "processFilesInReadAction")
        return (opensEditor && daemonListener) || cacheCleanup
    }
}
