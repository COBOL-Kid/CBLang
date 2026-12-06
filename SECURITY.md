# Security Policy

## Supported Versions

CBLang is currently in active early development. Security fixes are applied to the `main` branch.

## Reporting a Vulnerability

Please **do not** report security vulnerabilities through public GitHub issues.

Instead, report them privately using GitHub's **Private Vulnerability Reporting** feature:
1. Go to the **Security** tab of this repository.
2. Click **Advisories** → **Report a vulnerability**.

Include as much detail as possible (reproduction steps, sample `.cbl` input, expected vs. actual behavior, and environment details).

## Security Model & Scope

- **`cblang run` executes user-provided code locally:** `cblang run` transpiles COBOL source to Java, compiles it with `javac`, and executes it in a local JVM process with the invoking user's permissions. It is **not** a sandbox; do not run untrusted programs with elevated privileges.
- **In-scope issues** include unintended code injection during transpilation (e.g., crafted COBOL identifiers, literals, or comments breaking out of generated Java syntax), path traversal or unsafe file handling in `cblang build`/`run`, or unexpected `javac`/JVM argument or classpath injection.
