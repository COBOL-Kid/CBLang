# CBLang

**A modern approach to COBOL — transpiled to Java.**

> **Status:** Early planning / design phase.

## Overview

CBLang is a transpiler (written in Java) that takes COBOL-based source code, translates it into Java, and runs it on the JVM. The long-term goal is a **hybrid language**: preserving classic COBOL compatibility while gradually introducing modern language extensions and developer ergonomics.

At a high level, the target developer experience is straightforward: write COBOL/CBLang code, run a CLI command to transpile and execute it, and let the Java toolchain handle compilation and execution.

## Why Transpile to Java?

Rather than building a full standalone compiler and runtime from scratch, CBLang targets Java source code for two main reasons:

- **Leverage the Java/JVM ecosystem:** Reusing `javac`, the JVM, and standard Java tooling avoids building a low-level compiler backend while gaining portability, performance, and access to existing libraries.
- **Future z/OS considerations:** Targeting Java and the JVM keeps a practical path open for interoperability, workload integration, and modernization scenarios in z/OS environments down the road.

## High-Level Pipeline

```text
CBLang / COBOL Source (.cbl)
        │
        ▼
  Lexer & Parser
        │
        ▼
  Abstract Syntax Tree (AST)
        │
        ▼
  Java Code Generator (.java)
        │
        ▼
  javac ──▶ JVM Execution
```

## Planned Workflow (Conceptual)

The initial interface is planned as a CLI tool that handles transpiling and running programs end-to-end:

```bash
# Transpile and execute a program
cblang run hello.cbl

# (Optional) Emit generated Java source without running
cblang build hello.cbl
```

*(Exact CLI syntax and options are TBD.)*

## High-Level Roadmap

- **Phase 1 — MVP Transpiler & Runner**
  - Basic COBOL program structure
  - Variables, basic arithmetic, conditionals, and `DISPLAY`
  - CLI command to transpile to Java, compile, and run
- **Phase 2 — Core COBOL Features**
  - `PIC` clauses, fixed-point decimals, and structured records
  - `PERFORM` loops, paragraphs, and sections
  - Basic file I/O
- **Phase 3 — Modern Extensions & Platform Integration**
  - Modern syntax extensions layered alongside classic COBOL compatibility
  - Interoperability with Java libraries
  - Exploration of z/OS-specific considerations

## Key Design Hurdles to Explore

Some of the core challenges to work through as planning continues:

- **Data representation:** Mapping COBOL `PIC` clauses, fixed-point decimal math, and hierarchical/redefined records cleanly onto Java types (e.g., `BigDecimal`, generated classes, or runtime helpers).
- **Control flow:** Translating COBOL paragraphs, `PERFORM` ranges, and unstructured jumps into clean, valid Java.
- **Syntax compatibility:** Supporting classic COBOL conventions (such as fixed-format vs. free-format layout) without getting in the way of modern extensions.
- **z/OS considerations:** Accounting for future mainframe-oriented concerns such as character encoding (EBCDIC/UTF-8), record-oriented datasets, and execution environments.

## Planned Tech Stack

- **Transpiler Language:** Java
- **Target Output:** Java source (`.java`) running on the JVM
- **Build Tool / Java Version / Parser Strategy:** TBD
