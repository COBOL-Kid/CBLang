# Contributing to CBLang

Thank you for your interest in contributing to CBLang!

## Prerequisites

- **JDK 21** (Gradle is bundled via `./gradlew`)

## Local Development & Verification

Run both test suites before opening a pull request:

```bash
# Unit and fixture tests
./gradlew test

# Full opaque-box CLI E2E test suite (runs installDist automatically)
./gradlew e2eTest
```

## Guidelines

- Keep pull requests focused and small; avoid mixing unrelated refactors with feature or bugfix changes.
- Preserve existing classic COBOL compatibility and runtime semantics.
- Add or update tests in `src/test/` or `src/e2eTest/` for any behavioral change or bug fix.
- Update [README.md](README.md) (and relevant docs under `docs/`) if you change CLI flags, commands, or documented language behavior.
- Never commit secrets, tokens, or local IDE/environment files.
