---
title: Architecture
description: How the plugin talks to SLOOP, its service layers, its modules and where to start for a change.
---

# Architecture

## Architecture Overview

The plugin communicates with **SLOOP** (SonarLint Out-Of-Process) — the SLCORE analysis engine running as a separate child process.

**Communication model**
- **Plugin → SLOOP** (outbound): all calls go through `core/BackendService.kt`, an app-level IntelliJ service. It launches SLOOP via `SloopLauncher` and communicates over JSON-RPC using the `sonarlint-rpc-*` libraries.
- **SLOOP → Plugin** (inbound callbacks): SLOOP notifies the plugin through `SonarLintIntelliJClient.kt`, a singleton implementing `SonarLintRpcClientDelegate`.

**IntelliJ service layers**
Services are accessed via `SonarLintUtils.getService(Class)` (app-level) or `SonarLintUtils.getService(project, Class)` (project-level).
- App-level (one instance per IDE): `BackendService`, `SonarLintPlugin`
- Project-level (one instance per open project): `AnalysisSubmitter`, `ProjectBindingManager`, `AnalysisStatus`, `ReportTabManager`

**Where to look by change type**

| Change area | Start here |
|---|---|
| New backend RPC call | `core/BackendService.kt` |
| New SLOOP callback | `SonarLintIntelliJClient.kt` |
| Analysis trigger logic | `analysis/AnalysisSubmitter.kt`, `trigger/EditorOpenTrigger.kt` |
| Findings tab display | `ui/currentfile/FindingsPanel.kt` |
| Full report display | `ui/report/ReportPanel.kt` |
| SonarQube/SonarCloud connection | `core/ProjectBindingManager.java` |

## Module Structure

| Module | Purpose |
|---|---|
| `src/` | Main IntelliJ plugin code |
| `common/` | Shared plugin logic |
| `clion/`, `clion-resharper/` | CLion-specific code |
| `rider/` | Rider-specific code |
| `nodejs/` | Node.js language support |
| `git/` | Git integration |
| `test-common/` | Shared test utilities |
| `e2e/` | UI E2E tests (CI-only) |
