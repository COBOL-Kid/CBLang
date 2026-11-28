# CBLang — Agent Notes

## Project

CBLang is a Java-based transpiler for a hybrid COBOL language (classic COBOL compatibility with modern extensions) that emits Java source and executes it on the JVM, with future z/OS considerations in mind. The repo is currently in early planning; see [README.md](README.md) for the high-level overview and roadmap. Update this section with the actual module/package layout once code structure is established.

## Implementation style

Prefer the simplest change that is correct and maintainable. Extend existing types, flows, and helpers before inventing parallel abstractions or new layers.

Stay inside the requested scope. Do not expand into nearby cleanups, refactors, or “while we’re here” features unless asked. A few focused files beats a new subsystem.

If a fix or feature seems to need a large redesign, many new types, or a lot of branching, stop and ask instead of shipping a sprawling solution. Asking for a preference, a smaller scope, or help is encouraged.

Comments: use sparingly, prefer inline `//`, and only where behavior is non-obvious or easy to break (quirks, order dependencies, COBOL-to-Java semantic edges). Do not narrate what the code already says.

## Existing behavior

Before extending functionality, consider what existing behavior or classic COBOL compatibility your change might break. New features and modern extensions are cool, but not if they break existing transpilation or runtime semantics along the way.

## Testing

Add or update tests for behavior that matters, especially regressions across parsing, Java code generation, and end-to-end execution. Prefer a few focused, high-signal tests over many thin or overlapping ones. Extend an existing test when that covers the change; do not add suites, fixtures, or permutations that mostly restate the same path.

## Working conventions

Inspect `git status --short` first and preserve unrelated work. Do not use branch prefixes (e.g., `feat/`, `fix/`) when naming branches. Never print or commit credentials, tokens, or user state. Keep changes focused. If you alter a documented command, CLI flag, or language/architecture guarantee, update [README.md](README.md) (and any corresponding docs) in the same change.
