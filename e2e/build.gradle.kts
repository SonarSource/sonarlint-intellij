import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.intellij.platform")
    alias(libs.plugins.cyclonedx)
    alias(libs.plugins.kotlin)
}

apply(from = "${rootProject.projectDir}/gradle/module-conventions.gradle")

// E2E tests require IDEs whose test-framework JARs introduce transitive deps that vary by environment
dependencyLocking {
    lockMode.set(LockMode.LENIENT)
}

val intellijBuildType: String by project
val intellijBuildVersion: String by project
val ijVersion: String by project
val runIdeDirectory: String by project
description = "E2E tests for SonarLint IntelliJ"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

intellijPlatform {
    projectName = "sonarlint-intellij"
    buildSearchableOptions = false
}

dependencies {
    intellijPlatform {
        if (project.hasProperty("ijVersion")) {
            val type = ijVersion.split('-')[0]
            val version = ijVersion.split('-')[1]

            // First check if setup-qa-ide.sh set an environment variable
            val envVarPath = when (type) {
                "IC", "IU" -> System.getenv("IDEA_HOME")
                "CL" -> System.getenv("CLION_HOME")
                "RD" -> System.getenv("RIDER_HOME")
                "PY", "PC" -> System.getenv("PYCHARM_HOME")
                "PS" -> System.getenv("PHPSTORM_HOME")
                "GO" -> System.getenv("GOLAND_HOME")
                else -> null
            }

            if (envVarPath != null && File(envVarPath).exists()) {
                println("E2E tests: Using IDE from setup-qa-ide.sh: $envVarPath (ijVersion=$ijVersion)")
                local(envVarPath)
            } else {
                val isCI = System.getenv("CI") == "true"
                if (isCI) {
                    // On CI: FAIL - setup-qa-ide.sh should have provided the IDE
                    throw GradleException("""
                        |IDE not provided for E2E tests on CI (ijVersion=$ijVersion)
                        |Expected environment variable: ${when(type) {
                            "IC", "IU" -> "IDEA_HOME"
                            "CL" -> "CLION_HOME"
                            "RD" -> "RIDER_HOME"
                            "PY", "PC" -> "PYCHARM_HOME"
                            "PS" -> "PHPSTORM_HOME"
                            "GO" -> "GOLAND_HOME"
                            else -> "<IDE>_HOME"
                        }}
                        |
                        |This means setup-qa-ide.sh did not run successfully or did not set the environment variable.
                        |Check the 'Setup IDE' step in the workflow logs.
                    """.trimMargin())
                } else {
                    // Local development: fall back to downloading from Repox
                    println("E2E tests: WARNING: No *_HOME env var set, downloading $ijVersion from Repox (local development only)")
                    create(type, version) {
                        useCache = true
                    }
                }
            }
        } else {
            val ideaHome = System.getenv("IDEA_HOME")
            if (!ideaHome.isNullOrBlank() && File(ideaHome).exists()) {
                println("E2E tests: Using local IDE from IDEA_HOME=$ideaHome")
                local(ideaHome)
            } else {
                create(intellijBuildType, intellijBuildVersion)
            }
        }
        testFramework(TestFrameworkType.Platform)
        testFramework(TestFrameworkType.Bundled)
    }
    testImplementation(libs.e2e.orchestrator) {
        exclude(group = "org.slf4j", module = "log4j-over-slf4j")
    }
    testImplementation(libs.e2e.sonar.scala)
    testImplementation(libs.e2e.sonar.ws)
    testImplementation(libs.bundles.e2e.remote)
    // remote-robot → retrofit requests okhttp 3.14.x and sonar-ws 4.12.x; orchestrator brings okhttp-jvm 5.x.
    // Without this constraint both jars land on the ITS classpath with duplicate okhttp3 classes.
    constraints {
        testImplementation(libs.e2e.okhttp)
        // Brought by sonar-ws, must match the okhttp version
        testImplementation(libs.e2e.okhttp.logging)
    }
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testImplementation(libs.junit.four)
    testRuntimeOnly(libs.junit.launcher)
}

tasks {
    compileKotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    compileTestKotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    test {
        useJUnitPlatform {
            val tag = System.getenv("TEST_SUITE")
            if (!tag.isNullOrBlank()) {
                includeTags(tag)
            }
        }
        testLogging.showStandardStreams = true
    }
}

tasks.named<Test>("test") {
    // The IntelliJ Platform Gradle Plugin runs the tests on the selected IDE's bundled runtime, which the platform test
    // framework needs (JBR 25 from 2026.1). That runtime lacks modules SonarQube's Elasticsearch needs (jdk.jlink),
    // so Orchestrator starts SonarQube with a full JDK 21 instead (see SonarQubeConfiguration.kt).
    val java21 = javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
    jvmArgumentProviders += CommandLineArgumentProvider {
        listOf("-De2e.sonarqube.java.home=${java21.get().metadata.installationPath.asFile.absolutePath}")
    }
    // Edge serves api/search/versions under /artifactory only (/repox returns HTTP 404).
    systemProperty(
        "orchestrator.artifactory.url",
        if (System.getenv("CI") == "true") "https://repox.sonar.build/artifactory" else "https://repox.jfrog.io/artifactory"
    )
    val artifactoryToken = System.getenv("ARTIFACTORY_ACCESS_TOKEN")
        ?: System.getenv("ARTIFACTORY_PASSWORD")
    if (!artifactoryToken.isNullOrEmpty()) {
        systemProperty("orchestrator.artifactory.accessToken", artifactoryToken)
        systemProperty("orchestrator.artifactory.apiKey", artifactoryToken)
    }
}

val uiTestSubscriptionKey = layout.file(
    providers.environmentVariable("IDEA_SUBSCRIPTION_KEY_FILE")
        .filter { it.isNotBlank() }
        .map { file(it).absoluteFile }
).orElse(intellijPlatform.subscriptionKey)

val runIdeForUiTests by intellijPlatformTesting.runIde.registering {
    if (project.hasProperty("runIdeDirectory")) {
        localPath = file(runIdeDirectory)
    }

    task {
        jvmArgumentProviders += CommandLineArgumentProvider {
            listOf(
                "-Xmx1G",
                "-Drobot-server.port=8082",
                "-Drobot-server.host.public=true",
                "-Dsonarlint.internal.sonarcloud.url=https://sc-staging.io",
                "-Dsonarlint.internal.sonarcloud.api.url=https://api.sc-staging.io",
                "-Dsonarlint.internal.sonarcloud.websocket.url=wss://events-api.sc-staging.io/",
                "-Dsonarlint.internal.sonarcloud.us.url=https://us-sc-staging.io",
                "-Dsonarlint.internal.sonarcloud.us.api.url=https://api.us-sc-staging.io",
                "-Dsonarlint.internal.sonarcloud.us.websocket.url=wss://events-api.us-sc-staging.io",
                "-Dsonarlint.telemetry.disabled=true",
                "-Dsonarlint.monitoring.disabled=true",
                "-Dsonarlint.logs.verbose=true",
                "-Didea.trust.all.projects=true",
                "-Dide.show.tips.on.startup.default.value=false",
                "-Dide.experimental.ui.navbar.scroll=true",
                "-Djb.privacy.policy.text=<!--999.999-->",
                "-Djb.consents.confirmation.enabled=false",
                "-Deap.require.license=true"
            )
        }

        doFirst {
            if (project.hasProperty("slPluginDirectory")) {
                copy {
                    from(project.property("slPluginDirectory"))
                    into(sandboxPluginsDirectory)
                }
            }
            // UI-test IDE is not unit-test mode, so the bundled Python plugin refreshes
            // its PyPI package cache on startup. E2E tests never use that index; disable it so
            // the sandbox does not contact pypi.org.
            copy {
                from(layout.projectDirectory.dir("idea-config"))
                into(sandboxConfigDirectory)
            }
        }
    }

    plugins {
        robotServerPlugin(libs.versions.e2e.remote.get())
        // Only depend on building the root project plugin if slPluginDirectory is not provided
        if (!project.hasProperty("slPluginDirectory")) {
            localPlugin(rootProject.dependencies.project(":"))
        }
    }

    prepareSandboxTask {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
        subscriptionKey.set(uiTestSubscriptionKey)
    }
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "242.20224.300"
        }
        name = "sonarlint-intellij-e2e"
    }
    instrumentCode.set(false)
}

