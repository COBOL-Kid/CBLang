plugins {
    application
    id("com.diffplug.spotless") version "8.12.0"
    id("org.jetbrains.qodana") version "2026.3.2"
}

group = "dev.cblang"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

application {
    mainClass = "dev.cblang.cli.Main"
    applicationName = "cblang"
}

// Isolated opaque-box E2E sourceSet (src/e2eTest/java, src/e2eTest/resources):
// JavaBasePlugin does NOT wire custom sourceSets to sourceSets.main, enforcing
// zero compile/runtime visibility of dev.cblang.* internals.
val e2eTest = sourceSets.create("e2eTest")

val e2eTestImplementation = configurations.getByName("e2eTestImplementation")
val e2eTestRuntimeOnly = configurations.getByName("e2eTestRuntimeOnly")

dependencies {
    implementation(project(":cblang-runtime"))

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    e2eTestImplementation(platform("org.junit:junit-bom:6.1.3"))
    e2eTestImplementation("org.junit.jupiter:junit-jupiter")
    e2eTestRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

spotless {
    java {
        googleJavaFormat("2.0.0")
        formatAnnotations()
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.jar {
    manifest {
        attributes["Main-Class"] = "dev.cblang.cli.Main"
        attributes["Class-Path"] = "cblang-runtime.jar"
    }
}

// Keep compilation on 21 while exercising reflection and the installed CLI on another host JVM.
val testLauncher = javaToolchains.launcherFor {
    languageVersion = providers.gradleProperty("testJdk")
        .map { JavaLanguageVersion.of(it) }
        .orElse(java.toolchain.languageVersion)
}

tasks.withType<Test>().configureEach {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showCauses = true
        showExceptions = true
        showStackTraces = true
    }
}

tasks.test {
    javaLauncher = testLauncher
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
    useJUnitPlatform()
}

tasks.register<Test>("cobolSpecTest") {
    description = "Runs the COBOL Language Specification conformance test suite."
    group = "verification"

    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
    javaLauncher = testLauncher

    useJUnitPlatform {
        includeTags("spec")
    }
}

tasks.register<Test>("e2eTest") {
    description = "Runs the opaque-box E2E test suite against the installed cblang CLI."
    group = "verification"

    testClassesDirs = e2eTest.output.classesDirs
    classpath = e2eTest.runtimeClasspath
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)

    javaLauncher = testLauncher
    doFirst {
        environment("JAVA_HOME", javaLauncher.get().metadata.installationPath.asFile.absolutePath)
    }

    dependsOn("installDist")
    // Track installed CLI outputs as task inputs (without adding them to classpath)
    // so edits under src/main invalidate UP-TO-DATE checks for e2eTest.
    inputs.files(tasks.named("installDist"))

    val cblangBinProvider = providers.systemProperty("cblang.bin")
        .orElse(layout.buildDirectory.file("install/cblang/bin/cblang").map { it.asFile.absolutePath })
    inputs.property("cblang.bin", cblangBinProvider)
    jvmArgumentProviders.add(org.gradle.process.CommandLineArgumentProvider {
        listOf("-Dcblang.bin=${cblangBinProvider.get()}")
    })

    useJUnitPlatform {
        val rawTags = providers.systemProperty("e2e.tags").orNull
        if (!rawTags.isNullOrBlank()) {
            val tags = rawTags.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toTypedArray()
            if (tags.isNotEmpty()) {
                includeTags(*tags)
            }
        }
    }

    shouldRunAfter(tasks.test)
}
