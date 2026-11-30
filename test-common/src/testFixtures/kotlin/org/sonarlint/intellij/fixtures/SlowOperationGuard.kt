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
import org.mockito.Mockito

class SlowOperationGuard : AutoCloseable {
    private val reports = ConcurrentLinkedQueue<Throwable>()
    private val logger = Logger.getLogger("#${SlowOperations::class.java.name}")
    private val originalLevel = logger.level
    private val registryOverrides = Disposer.newDisposable("Light test slow operation registry overrides")
    private val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            if (record.message?.startsWith("Slow operations are prohibited on EDT.") == true) {
                reports.add(record.thrown ?: AssertionError(record.message))
            }
        }

        override fun flush() = Unit
        override fun close() = Unit
    }

    // On IntelliJ 2024.2 unit-test mode short-circuits the registry. Mockito's override is local to the EDT.
    private val bypassOverride = run {
        EDT.assertIsEdt()
        Mockito.mockStatic(
            SlowOperations::class.java,
            Mockito.withSettings().stubOnly().defaultAnswer { invocation ->
                if (invocation.method.name == "assertSlowOperationsAreAllowed" && isTrackedSlowOperation()) {
                    null
                } else {
                    invocation.callRealMethod()
                }
            },
        )
    }

    init {
        try {
            bypassOverride.`when`<Boolean>(SlowOperations::isAlwaysAllowed).thenReturn(false)
            Registry.get("ide.slow.operations.assertion").setValue(true, registryOverrides)
            Registry.get("ide.slow.operations.assertion.other").setValue(true, registryOverrides)
            // TestLoggerFactory sends error reports to JUL at INFO before throwing.
            if (!logger.isLoggable(Level.INFO)) {
                logger.level = Level.INFO
            }
            logger.addHandler(handler)
            currentGuard.set(this)
        } catch (failure: Throwable) {
            runCatching { close() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    fun assertNoViolations() {
        val violations = reports.toList()
        if (violations.isNotEmpty()) {
            val failure = AssertionError("IntelliJ reported ${violations.size} slow operation(s) on the EDT")
            violations.forEach(failure::addSuppressed)
            throw failure
        }
    }

    override fun close() {
        RunAll.runAll(
            { if (currentGuard.get() === this) currentGuard.remove() },
            { bypassOverride.close() },
            { Disposer.dispose(registryOverrides) },
            {
                logger.removeHandler(handler)
                logger.level = originalLevel
            },
        )
    }

    fun reports(): List<Throwable> = reports.toList()

    fun acknowledge(matching: (Throwable) -> Boolean) {
        reports.removeIf(matching)
    }

    private fun isTrackedSlowOperation(): Boolean {
        val stack = Thread.currentThread().stackTrace
        fun contains(owner: String, method: String) = stack.any { it.className == owner && it.methodName == method }
        if (!contains("com.intellij.workspaceModel.core.fileIndex.impl.WorkspaceFileIndexDataImpl", "ensureIsUpToDate")) {
            return false
        }
        // Project ownership stays visible. SLI-3096 moves that lookup off the EDT, and a direct index call must still fail.
        if (contains("com.intellij.psi.impl.PsiDocumentManagerImpl", "assertFileIsFromCorrectProject")) {
            return false
        }
        val opensEditor = contains("com.intellij.openapi.fileEditor.impl.TestEditorManagerImpl", "doOpenTextEditor")
        val daemonListener = contains("com.intellij.codeInsight.daemon.impl.DaemonListeners\$4", "editorCreated")
        // Reader mode checks ignored roots while the test editor is created. That is fixture editor setup, not project ownership.
        val readerMode = contains("com.intellij.codeInsight.editorActions.ReaderModeEditorFactoryListener", "editorCreated")
        val cacheCleanup = contains("com.intellij.testFramework.common.TestApplicationKt", "cleanupApplicationCaches") &&
            contains("com.intellij.util.indexing.events.ChangedFilesCollector", "processFilesInReadAction")
        // addFileToProject checks ignored roots through FileManagerImpl. That is fixture file creation, not project ownership.
        val createsFixtureFile = contains("com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl", "addFileToProject") &&
            contains("com.intellij.psi.impl.file.impl.FileManagerImpl", "findFile")
        return (opensEditor && (daemonListener || readerMode)) || cacheCleanup || createsFixtureFile
    }

    companion object {
        private val currentGuard = ThreadLocal<SlowOperationGuard>()

        fun current(): SlowOperationGuard = checkNotNull(currentGuard.get()) {
            "SlowOperationGuard is only installed on the EDT for light tests"
        }
    }
}
