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
package org.sonarlint.intellij.ui.page

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.content.Content
import com.intellij.util.ui.tree.TreeModelAdapter
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.event.TreeModelEvent
import javax.swing.tree.TreePath
import org.mockito.Mockito.spy
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.whenever
import org.sonarlint.intellij.fixtures.readOnEdt
import org.sonarlint.intellij.fixtures.walkComponents
import org.sonarlint.intellij.ui.nodes.FileNode
import org.sonarlint.intellij.ui.report.ReportPanel
import org.sonarlint.intellij.ui.tree.IssueTree
import org.sonarlint.intellij.ui.tree.SecurityHotspotTree

class ReportInstancePage internal constructor(private val content: Content) {
    fun select() = readOnEdt {
        checkNotNull(content.manager).setSelectedContent(content)
    }

    fun search(vararg queries: String) = readOnEdt {
        val field = (content.component as ReportPanel).requireFiltersPanel().searchField
        queries.forEach { field.text = it }
    }

    fun recordIssueUpdates(): List<List<String>> = readOnEdt {
        val updates = CopyOnWriteArrayList<List<String>>()
        content.component.walkComponents().filterIsInstance<IssueTree>().forEach { tree ->
            tree.model.addTreeModelListener(object : TreeModelAdapter() {
                override fun treeStructureChanged(event: TreeModelEvent) {
                    val messages = FindingsTreePage(tree).issues.map { it.message }
                    if (messages.isNotEmpty()) updates.add(messages)
                }
            })
        }
        updates
    }

    fun recordRefreshThreads(): List<Thread> = readOnEdt {
        val threads = CopyOnWriteArrayList<Thread>()
        val panel = spy(content.component as ReportPanel)
        doAnswer {
            threads.add(Thread.currentThread())
            it.callRealMethod()
        }.whenever(panel).refreshView()
        content.component = panel
        threads
    }

    fun collapseIssueFile(file: VirtualFile) = readOnEdt {
        val (tree, path) = issueFilePath(file)
        tree.collapsePath(path)
    }

    fun isIssueFileExpanded(file: VirtualFile): Boolean = readOnEdt {
        val (tree, path) = issueFilePath(file)
        tree.isExpanded(path)
    }

    private fun issueFilePath(file: VirtualFile): Pair<IssueTree, TreePath> {
        for (tree in content.component.walkComponents().filterIsInstance<IssueTree>()) {
            for (row in 0 until tree.rowCount) {
                val path = tree.getPathForRow(row)
                if ((path.lastPathComponent as? FileNode)?.file() == file) return tree to path
            }
        }
        error("No issue file node for ${file.path}")
    }

    val title: String get() = readOnEdt { content.displayName }
    val isSelected: Boolean get() = readOnEdt { content.manager?.selectedContent === content }
    val messages: List<String> get() = readOnEdt {
        content.component.walkComponents().filterIsInstance<IssueTree>()
            .flatMap { FindingsTreePage(it).issues }.map { it.message }.toList()
    }
    val isShowingHotspots: Boolean get() = readOnEdt {
        content.component.walkComponents().filterIsInstance<SecurityHotspotTree>().any { it.isVisible }
    }
    val statusTexts: List<String> get() = readOnEdt {
        content.component.walkComponents().filterIsInstance<JBLabel>()
            .mapNotNull { it.text }.filter { it.startsWith("Analysis ongoing") }.toList()
    }
}
