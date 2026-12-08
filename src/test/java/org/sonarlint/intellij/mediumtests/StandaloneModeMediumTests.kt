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
package org.sonarlint.intellij.mediumtests

import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.sonarlint.intellij.AbstractSonarLintLightTests
import org.sonarlint.intellij.analysis.AnalysisCallback
import org.sonarlint.intellij.analysis.AnalysisReadinessCache
import org.sonarlint.intellij.analysis.AnalysisResult
import org.sonarlint.intellij.analysis.AnalysisSubmitter
import org.sonarlint.intellij.common.util.SonarLintUtils.getService
import org.sonarlint.intellij.core.BackendService
import org.sonarlint.intellij.finding.issue.LiveIssue
import org.sonarlint.intellij.fs.VirtualFileEvent
import org.sonarsource.sonarlint.core.rpc.protocol.common.Language
import org.sonarsource.sonarlint.plugin.api.module.file.ModuleFileEvent

@DisabledOnOs(OS.WINDOWS)
class StandaloneModeMediumTests : AbstractSonarLintLightTests() {

    @BeforeEach
    fun waitForReady() {
        Awaitility.await().atMost(30, TimeUnit.SECONDS).untilAsserted {
            assertThat(getService(project, AnalysisReadinessCache::class.java).isModuleReady(module)).isTrue()
        }
    }

    @Test
    fun should_analyze_java_file() {
        val issues = analyzeFile("src/Main.java", Language.JAVA)
        assertThat(issues.map { it.getRuleKey() }).contains("java:S106")
    }

    @Test
    fun should_analyze_xml_file() {
        analyzeWithoutBundledAnalyzer("src/file.xml", Language.XML)
    }

    @Test
    fun should_analyze_css_file() {
        analyzeWithoutBundledAnalyzer("src/style.css", Language.CSS)
    }

    @Test
    fun should_analyze_dockerfile() {
        analyzeWithoutBundledAnalyzer("src/Dockerfile", Language.DOCKER)
    }

    @Test
    fun should_analyze_python_file() {
        analyzeWithoutBundledAnalyzer("src/file.py", Language.PYTHON)
    }

    @Test
    fun should_analyze_cloudformation_file() {
        analyzeWithoutBundledAnalyzer("src/CloudFormation.yaml", Language.CLOUDFORMATION, Language.YAML)
    }

    @Test
    fun should_analyze_kubernetes_file() {
        analyzeWithoutBundledAnalyzer("src/k8s.yaml", Language.KUBERNETES, Language.CLOUDFORMATION, Language.YAML)
    }

    @Test
    fun should_analyze_terraform_file() {
        analyzeWithoutBundledAnalyzer("src/Terraform.tf", Language.TERRAFORM)
    }

    @Test
    fun should_analyze_html_file() {
        analyzeWithoutBundledAnalyzer("src/file.html", Language.HTML)
    }

    @Test
    fun should_analyze_kotlin_file() {
        analyzeWithoutBundledAnalyzer("src/file.kt", Language.KOTLIN)
    }

    @Test
    fun should_analyze_php_file() {
        analyzeWithoutBundledAnalyzer("src/file.php", Language.PHP)
    }

    @Test
    fun should_analyze_ruby_file() {
        analyzeWithoutBundledAnalyzer("src/file.rb", Language.RUBY)
    }

    /**
     * XML, CSS, Python, Kotlin, PHP, Ruby, HTML, and IaC analyzers are no longer embedded. With their languages turned off,
     * nothing downloads them, so the analysis must report no issue. Another test in the JVM may have turned them on.
     */
    private fun analyzeWithoutBundledAnalyzer(relativePath: String, vararg languages: Language) {
        LanguageEnablement.setEnabled(languages.toSet(), false)

        assertThat(analyzeFile(relativePath)).isEmpty()
    }

    private fun analyzeFile(relativePath: String, vararg languages: Language): Collection<LiveIssue> {
        if (languages.isNotEmpty()) {
            enableLanguagesForAnalysis(languages.toSet())
        }
        val file = createRealFile(relativePath)
        val resultRef = AtomicReference<AnalysisResult>()
        val errorRef = AtomicReference<Throwable>()

        getService(project, AnalysisSubmitter::class.java).analyzeFilesWithCallback(
            setOf(file),
            object : AnalysisCallback {
                override fun onSuccess(result: AnalysisResult) {
                    resultRef.set(result)
                }

                override fun onError(e: Throwable) {
                    e.printStackTrace()
                    errorRef.set(e)
                }
            }
        )

        Awaitility.await().atMost(30, TimeUnit.SECONDS).until {
            resultRef.get() != null || errorRef.get() != null
        }

        if (errorRef.get() != null) {
            throw RuntimeException("Analysis failed for $relativePath", errorRef.get())
        }

        val issues = resultRef.get().findings.issuesPerFile[file] ?: emptyList()

        updateSloopFileSystem(ModuleFileEvent.Type.DELETED, file)
        
        return issues
    }

    private fun createRealFile(relativePath: String): VirtualFile {
        val sourcePath = Path.of(testDataPath, relativePath).toAbsolutePath()
        if (!Files.exists(sourcePath)) {
            throw RuntimeException("Test file not found: $sourcePath")
        }
        val content = Files.readString(sourcePath)

        val psiFile = createTestPsiFile(relativePath, content)
        val virtualFile = psiFile.virtualFile

        updateSloopFileSystem(ModuleFileEvent.Type.CREATED, virtualFile)
        
        // Give backend time to process
        Thread.sleep(3000)
        
        return virtualFile
    }

    private fun updateSloopFileSystem(type: ModuleFileEvent.Type, file: VirtualFile) {
        val events = mapOf(module to listOf(VirtualFileEvent(type, file)))
        runFixtureIo { getService(BackendService::class.java).updateFileSystem(events, true) }
    }
}
