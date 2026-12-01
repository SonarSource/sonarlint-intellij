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
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.impl.DocumentMarkupModel
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.TestInfo
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.extension.RegisterExtension
import java.lang.reflect.Method

@ExtendWith(RunInEdtInterceptor::class)
abstract class AbstractLightTests : BasePlatformTestCase() {
    private var fixtureProjectLocator: Disposable? = null

    // Register first so other per-test extensions finish cleanup before we check for leaks.
    @Order(0)
    @RegisterExtension
    @JvmField
    internal val guards = LightTestGuardsExtension()

    @BeforeEach
    fun beforeEachLightTest(testInfo: TestInfo) {
        // explicitly call TestCase.setName as IntelliJ relies on it for the setup
        name = testInfo.testMethod.map(Method::getName).orElseGet { "test" }
        super.setUp()
        val parent = Disposer.newDisposable("Fixture project locator")
        fixtureProjectLocator = parent
        FixtureProjectLocator.install(parent)
        initializeProjectLifetimeServices()
        guards.start(testRootDisposable, project)
    }

    protected open fun initializeProjectLifetimeServices() {
        // The first undo-transparent command creates Local History listeners owned by the reused project.
        // Initialize them before taking the disposable baseline, even if the first such command is in teardown.
        UndoManager.getInstance(project)
        CommandProcessor.getInstance().runUndoTransparentAction {}
        // Its project-lifetime cleanup is installed lazily on first editor use.
        DocumentMarkupModel.forDocument(EditorFactory.getInstance().createDocument(""), project, false)
    }

    @AfterEach
    fun afterEachLightTest() {
        val parent = fixtureProjectLocator
        fixtureProjectLocator = null
        try {
            // closeOpenFiles resolves project ownership. Keep the off-EDT locator until that commit finishes.
            super.tearDown()
        } finally {
            if (parent != null) {
                Disposer.dispose(parent)
                FixtureProjectLocator.clearCachedInstance()
            }
        }
    }
}
