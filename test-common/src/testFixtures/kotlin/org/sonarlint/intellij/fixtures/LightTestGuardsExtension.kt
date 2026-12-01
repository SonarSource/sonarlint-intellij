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
import com.intellij.testFramework.RunAll
import com.intellij.testFramework.runInEdtAndWait
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.ExtensionContext

internal class LightTestGuardsExtension : AfterEachCallback {
    private var checkAfterTeardown: (() -> Unit)? = null

    fun start(testRoot: Disposable, project: Disposable) {
        val disposables = DisposableLeakTracker(testRoot, project)
        val threads = PluginThreadLeakTracker()
        val slowOperations = SlowOperationGuard()
        checkAfterTeardown = {
            RunAll.runAll(
                { runInEdtAndWait { slowOperations.use { pumpEdt() } } },
                { slowOperations.assertNoViolations() },
                { disposables.assertNoLeaks() },
                { threads.assertNoLeaks() },
            )
        }
    }

    override fun afterEach(context: ExtensionContext) {
        try {
            checkAfterTeardown?.invoke()
        } finally {
            checkAfterTeardown = null
        }
    }
}
