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
package org.sonarlint.intellij.fs

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.testFramework.replaceService
import java.util.concurrent.ExecutorService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.atMostOnce
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.verifyNoMoreInteractions
import org.sonarlint.intellij.AbstractSonarLintLightTests
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.core.ProjectBindingManager
import org.sonarlint.intellij.fixtures.RunTestOffEdt
import org.sonarlint.intellij.fixtures.readOnEdt
import org.sonarsource.sonarlint.plugin.api.module.file.ModuleFileEvent

private const val FILE_NAME = "main.py"

@RunTestOffEdt
class VirtualFileSystemListenerTests : AbstractSonarLintLightTests() {

    private val executor = mock<ExecutorService>()
    private val listener = VirtualFileSystemListener()

    @BeforeEach
    fun prepare() {
        replaceProjectService(ProjectBindingManager::class.java, projectBindingManager)
        actualBackendService = ApplicationManager.getApplication().getService(BackendService::class.java)
        backendService = mock(BackendService::class.java)
        ApplicationManager.getApplication().replaceService(BackendService::class.java, backendService, testRootDisposable)
        file = myFixture.copyFileToProject(FILE_NAME, FILE_NAME)
        replaceApplicationService(VirtualFileSystemEventsHandler::class.java, DefaultVirtualFileSystemEventsHandler(executor))
    }

    @AfterEach
    fun cleanup() {
        ApplicationManager.getApplication().replaceService(BackendService::class.java, actualBackendService, applicationLevelDisposable)
    }

    @Test
    fun should_notify_of_a_file_deleted_event() {
        val vFileEvent = VFileDeleteEvent(null, file, false)

        dispatch(vFileEvent, listener::before)

        verifyFileEvent(ModuleFileEvent.Type.DELETED, file)
    }

    @Test
    fun should_not_notify_of_an_idea_project_file() {
        val projectFile = myFixture.copyFileToProject("file.txt", ".idea/file.txt")
        val vFileEvent = VFileDeleteEvent(null, projectFile, false)

        dispatch(vFileEvent, listener::before)

        verifyNoInteractions(backendService)
    }

    @Test
    fun should_notify_of_a_file_modified_event() {
        val vFileEvent = VFileContentChangeEvent(null, file, 0L, 0L, false)

        dispatch(vFileEvent, listener::after)

        verifyFileEvent(ModuleFileEvent.Type.MODIFIED, file)
    }

    @Test
    fun should_notify_of_a_file_created_event() {
        val vFileEvent = VFileCreateEvent(null, file.parent, FILE_NAME, false, null, null, false, null)

        dispatch(vFileEvent, listener::after)

        verifyFileEvent(ModuleFileEvent.Type.CREATED, file)
    }

    @Test
    fun should_notify_of_a_file_copied_event() {
        val copiedFile = myFixture.copyFileToProject(FILE_NAME, "$FILE_NAME.cp.py")
        val vFileEvent = VFileCopyEvent(null, file, file.parent, "$FILE_NAME.cp.py")

        dispatch(vFileEvent, listener::after)

        verifyFileEvent(ModuleFileEvent.Type.CREATED, copiedFile)
    }

    @Test
    fun should_notify_of_a_file_deleted_event_before_a_file_is_moved() {
        val vFileEvent = VFileMoveEvent(null, file, file.parent)

        dispatch(vFileEvent, listener::before)

        verifyFileEvent(ModuleFileEvent.Type.DELETED, file)
    }

    @Test
    fun should_notify_of_a_file_created_event_after_a_file_is_moved() {
        val vFileEvent = VFileMoveEvent(null, file, file.parent)

        dispatch(vFileEvent, listener::after)

        verifyFileEvent(ModuleFileEvent.Type.CREATED, file)
    }

    @Test
    fun should_not_notify_of_a_file_property_changed_event() {
        val vFileEvent = VFilePropertyChangeEvent(null, file, VirtualFile.PROP_NAME, "oldName", "newName", false)

        dispatch(vFileEvent, listener::after)

        verifyNoInteractions(backendService)
    }

    @Test
    fun should_not_notify_when_event_happens_on_an_empty_directory() {
        val directory = myFixture.tempDirFixture.findOrCreateDir("emptyDir")
        val vFileEvent = VFileDeleteEvent(null, directory, false)

        dispatch(vFileEvent, listener::after)

        verifyNoInteractions(backendService)
    }

    @Test
    fun should_notify_about_subfiles_when_event_happens_on_a_directory() {
        val directory = readOnEdt { myFixture.copyDirectoryToProject("sub/folder", "sub/folder") }
        val subfileName = "subfile.py"
        val childFile = directory.findChild(subfileName)!!
        val vFileEvent = VFileDeleteEvent(null, directory, false)

        dispatch(vFileEvent, listener::before)

        verifyFileEvent(ModuleFileEvent.Type.DELETED, childFile)
    }

    private fun dispatch(event: VFileEvent, notify: (List<VFileEvent>) -> Unit) {
        clearInvocations(backendService, executor)
        WriteAction.runAndWait<RuntimeException> { notify(listOf(event)) }
        verifyNoInteractions(backendService)

        // Run the work submitted by this callback on the JUnit thread, after releasing the write lock.
        val work = argumentCaptor<Runnable>()
        verify(executor, atMostOnce()).submit(work.capture())
        work.allValues.forEach(Runnable::run)
    }

    private fun verifyFileEvent(type: ModuleFileEvent.Type, file: VirtualFile) {
        verify(backendService).updateFileSystem(mapOf(module to listOf(VirtualFileEvent(type, file))), false)
        verifyNoMoreInteractions(backendService)
    }

    private var projectBindingManager: ProjectBindingManager = mock()
    private lateinit var backendService: BackendService
    private lateinit var actualBackendService: BackendService
    private lateinit var file: VirtualFile

}
