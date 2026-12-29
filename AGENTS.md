# sonarlint-intellij

SonarQube plugin for JetBrains IDEs providing code quality and security feedback directly in the IDE.

This file is an index, not a manual: keep it under 150 lines and read only the docs the task needs.

## This repository is public

Anyone can read it, including its git history. That covers code, comments, docs, test data, commit messages and pull requests.
Never write any of the following here, even when asked to, or when it is the reason for a change:

- Security: undisclosed vulnerabilities, how to exploit them, or what a security fix protects against. Commit such a fix as `Fix <ticket ID>`.
- Credentials: their values, where they are stored, who can use them, how they are rotated.
- Infrastructure: internal hostnames, IP addresses, URLs and accounts, and the limits or gaps of internal systems.
- Business: customer names or data, incidents, contracts, unannounced plans.
- People: names, contact details, on-call rotations, internal chat channels.

When a decision rests on such information, record the rule and only the reasoning that can be public; cite the ticket ID for the rest.
Then tell the user what you left out and suggest an internal home for it, such as Confluence.
Information that is already public, such as documented product features or how to report a vulnerability, is fine.

## Scope

This repository holds the SonarQube for IntelliJ plugin, including its CLion and Rider support.
The analysis engine, SLOOP, lives in `SonarSource/sonarlint-core`, and the analyzers live in their own repositories.
The plugin consumes both as dependencies declared in `gradle/libs.versions.toml`.

## Commands

Set up Java 21 and Artifactory access first: `docs/development.md`.

**Compile only** — fastest, catches syntax/type errors:
```bash
./gradlew compileKotlin compileTestKotlin
```

**Unit and integration tests** — excludes E2E tests and build artifact:
```bash
./gradlew -x :e2e:check -x :buildPlugin -x :buildPluginBlockmap -x :cyclonedxBom check
```

**Build plugin only** — no tests:
```bash
./gradlew -x test -x :e2e:check :buildPlugin
```

**Full check and build** (excludes E2E tests, which are CI-only):
```bash
./gradlew -x :e2e:check check buildPlugin
```

**Plugin compatibility verification** (local, minimal):
```bash
./gradlew :verifyPlugin
```

## Tests

Default to integration tests: light tests that run the real SLOOP backend and fake only the outside world.
Read `docs/testing.md` before writing or changing a test.

## Dependencies

Dependencies are declared in `gradle/libs.versions.toml`. Lock files (`gradle.lockfile` in each module) are committed and must stay in sync.
After adding, removing, or updating any dependency, regenerate all lock files with the command in `gradle/README.md`.
Always commit the updated lock files together with the dependency change.

## Documentation

`docs/` describes the repository as it is now. Read `docs/documentation-conventions.md` before editing it.
Update the affected doc in the same change as the code. Start from `docs/index.md`.
