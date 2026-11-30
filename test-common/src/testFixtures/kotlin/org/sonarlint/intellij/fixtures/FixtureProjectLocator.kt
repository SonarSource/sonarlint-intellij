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

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectLocator
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.serviceContainer.ComponentManagerImpl
import java.util.concurrent.Callable
import java.util.concurrent.TimeUnit

internal class FixtureProjectLocator(private val delegate: ProjectLocator) : ProjectLocator() {
    override fun guessProjectForFile(file: VirtualFile): Project? = delegate.guessProjectForFile(file)

    override fun getProjectsForFile(file: VirtualFile): Collection<Project?> {
        val application = ApplicationManager.getApplication()
        // An EDT write lock cannot be held while the worker acquires the index's read lock.
        if (!application.isDispatchThread || application.isWriteAccessAllowed || !isFixtureOwnershipLookup()) {
            return delegate.getProjectsForFile(file)
        }
        // The application executor turns ProcessCanceledException into a null result.
        val lookup = application.executeOnPooledThread(Callable { runCatching { delegate.getProjectsForFile(file) } })
        return try {
            // Preserve the SDK assertion's synchronous result without dispatching unrelated editor callbacks.
            lookup.get(10, TimeUnit.SECONDS).getOrThrow()
        } finally {
            if (!lookup.isDone) lookup.cancel(true)
        }
    }

    companion object {
        fun install(parent: Disposable) {
            val application = ApplicationManager.getApplication() as ComponentManagerImpl
            val original = ProjectLocator.getInstance()
            application.replaceServiceInstance(ProjectLocator::class.java, FixtureProjectLocator(original), parent)
            // getInstance() keeps the first service it loaded. Drop that cache or the replacement is never called.
            clearCachedInstance()
        }

        fun clearCachedInstance() {
            val cached = ProjectLocator::class.java.getDeclaredField("instance")
            cached.isAccessible = true
            cached.set(null, null)
        }

        private fun isFixtureOwnershipLookup(): Boolean {
            return Thread.currentThread().stackTrace.any {
                it.className == "com.intellij.psi.impl.PsiDocumentManagerImpl" &&
                    it.methodName == "assertFileIsFromCorrectProject"
            }
        }
    }
}
