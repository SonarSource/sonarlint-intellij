---
title: Testing
description: Which test level to choose, the harnesses to use, what to fake and how to run tests.
---

# Testing

## Choose a test level

1. Default: an integration test, written as a light test in `src/test`. Use `AbstractSonarLintLightTests` for services, listeners and actions, and `AbstractSonarLintUILightTests` for UI.
2. Unit test (plain JUnit): only for pure logic that needs neither the IDE nor the backend, such as `src/test/java/org/sonarlint/intellij/finding/TextRangeMatcherTest.kt`.
3. Heavy test (`AbstractSonarLintHeavyTests`): when the test needs several modules or content roots, as in `src/test/java/org/sonarlint/intellij/integrationtests/MultiModuleIntegrationTests.kt`.
4. E2E test in `e2e/`: only for behavior that needs a full IDE instance.

**Prefer light tests over heavy UI tests.** Cover new UI behavior with a light test in `src/test`: subclass `AbstractSonarLintUILightTests` and drive the UI through page objects (`ui/page`). Light tests run on every build, on all OSes, in seconds. Only add a Remote Robot test in `e2e/` for behavior that needs a full IDE instance, such as flavor-specific project import.

Test through what the user or the IDE calls (actions, extension points, services, page objects), not internal collaborators.

## Harnesses and fixtures

Extension-driven UI coverage uses `AbstractSonarLintLightTests` with production extension points and headless tool-window registration. See [test-common/LIGHT_UI_TESTS.md](../test-common/LIGHT_UI_TESTS.md).

| Need | Use |
|---|---|
| Base class for root module tests | `src/test/java/org/sonarlint/intellij/AbstractSonarLintLightTests.java` |
| Base class for UI tests, `awaitUntilAsserted` for asynchronous results | `src/test/java/org/sonarlint/intellij/AbstractSonarLintUILightTests.kt` |
| Light test in another module, such as `git/` | `AbstractLightTests` in `test-common/` |
| Notifications sent by an action | `recordNotifications()`, called before the action |
| Analysis of a language that is not enabled by default | `enableLanguagesForAnalysis()` |
| Page objects | `src/test/java/org/sonarlint/intellij/ui/page` |

Light tests fail on leaked disposables, leaked plugin threads and slow operations on the UI thread (`LightTestGuardsExtension`).
See `test-common/README.md` for the shared base classes.

## Fake or real

**Use the real SLOOP, mock the outside world.** Light tests start the real SLOOP backend, so the feature is exercised end to end through the plugin and SLCORE. Do not replace `BackendService` with a mock. Instead, fake what lies outside the plugin and SLOOP: SonarQube Server/Cloud, downloaded binaries, tools installed on the machine, the user's terminal. Where the real tool can be isolated, prefer it to a fake. For example, `AiIntegrationsTabLightTests` installs the real SonarQube CLI (`SonarQubeCli`, the latest release resolved from Artifactory by the `sonarqubeCli` configuration), runs its commands in the real IDE terminal, and signs it in through a real IDE connection to a fake SonarQube Server. Only what would download the CLI or open a browser replaces the `CliTerminalAdapter` service, with a `RecordingTerminal`: installing and the browser sign-in.

To fake SonarQube Server or Cloud, register `MockWebServerExtension` (in `test-common`) and answer the requests the test expects; SLOOP then talks to it through a real connection.

The `:test` task gives SLOOP its own user home (`build/sloop-user-home`) and an empty tool search path (`sonarlint.internal.ai.searchPath`, which replaces `PATH`, and `/etc/paths` on macOS), so tools installed on the machine do not leak into tests. SLOOP still searches the official install locations, now under that user home, so put fake tools there. `HOME`, `SONAR_USER_HOME` and `SONARQUBE_CLI_KEYCHAIN_FILE` point there too, so the real SonarQube CLI, its install script and `sonar integrate` never change the machine's own setup, shell profile or keychain. SLOOP splits its JVM options on spaces, so this only works from a checkout path without spaces; otherwise the tests that need it are skipped.

The `:test` task also replaces binaries.sonarsource.com with a local server (`FakeBinariesServer` in `build.gradle.kts`): SLOOP downloads the real analyzer JARs of the `fakeBinaries` configuration from it, and any other analyzer download fails. This isolation is set up for the root `:test` task only, not for the tests of other modules.

## Avoid

- Mocking `BackendService` or other plugin internals in new tests. Some existing tests do; do not copy them.
- Constructing plugin UI classes in a test. Reach them through extension points and page objects (`test-common/LIGHT_UI_TESTS.md`).
- A heavy or E2E test for behavior a light test can cover.

## Run

One test class in the root module, or in another module:

```bash
./gradlew :test --tests 'org.sonarlint.intellij.LanguageSuggestionTests'
./gradlew :git:test --tests 'org.sonarlint.intellij.git.GitRepoTests'
```

The commands for the whole suite are in `AGENTS.md`.

## E2E tests

E2E tests require a running display and `SONARCLOUD_IT_TOKEN`. Supported on **Windows and Linux only** — macOS is not supported due to native file dialog incompatibility with the UI test framework.

CI coverage (PR path filter and weekly full/EAP matrix) is documented in [`e2e/README.md`](../e2e/README.md).

On headless Linux, `xvfb` is required. On Windows and Linux with a display, start the IDE with the plugin, wait for it to be ready, then run the tests:

```bash
./gradlew :e2e:runIdeForUiTests -PijVersion=IC-2024.2 &
./gradlew :e2e:check -PijVersion=IC-2024.2
```
