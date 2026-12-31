---
title: Development setup
description: Prerequisites, Artifactory configuration and running the plugin locally.
---

# Development setup

## Prerequisites

- **Java 21** — install via your preferred tool (e.g. [mise](https://mise.jdx.dev/), sdkman, homebrew)
- **Gradle** — use the `./gradlew` wrapper; no separate installation needed

> CI uses `mise` (`mise.toml` defines the full toolchain including `gh`, `jfrog-cli`, and `maven`). For local development the wrapper and a JDK 21 are sufficient.

## Artifactory Configuration

Team builds resolve dependencies through Artifactory. Without the URL, username and token, `settings.gradle.kts` falls back to Maven Central and the public JetBrains repositories, where some dependencies may be unavailable.

**Local development** — add to `~/.gradle/gradle.properties`:
```properties
artifactoryUrl=https://repox.jfrog.io/artifactory
artifactoryUsername=<your-username>
artifactoryPassword=<your-access-token>
```

> CI uses environment variables instead (`ARTIFACTORY_URL`, `ARTIFACTORY_USERNAME`, `ARTIFACTORY_ACCESS_TOKEN`). Environment variables take priority over `gradle.properties` if both are set.

## Running the plugin locally

To launch an IntelliJ instance with the plugin installed for manual validation:

```bash
./gradlew :runLocalIde
```

This downloads IntelliJ Community 2024.2 on first run. To use a local IDE installation instead:

```bash
./gradlew :runLocalIde -PrunIdeDirectory=<path-to-ide>
```

> On macOS, `<path-to-ide>` must point to the `Contents` directory inside the `.app` bundle (e.g. `"/Applications/IntelliJ IDEA.app/Contents"`).

The sandbox (instance files, JDK config) is stored under `build/sonarlint-test`. Running `./gradlew clean` will wipe it.

## Optional: local IDE installation

Set these to skip downloading the IDE during builds (significantly faster first run):

```bash
IDEA_HOME=<path-to-intellij-installation>
CLION_HOME=<path-to-clion-installation>
RIDER_HOME=<path-to-rider-installation>
ULTIMATE_HOME=<path-to-intellij-ultimate-installation>
```

Alternatively, pass via Gradle property:
```bash
./gradlew :runLocalIde -PrunIdeDirectory=<path-to-ide>
```
