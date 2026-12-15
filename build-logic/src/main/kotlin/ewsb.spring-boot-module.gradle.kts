// Convention plugin applied by every runnable module in this repo.
// Usage in a module:  plugins { id("ewsb.spring-boot-module") }

import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    id("org.springframework.boot")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

dependencies {
    // Spring Boot's BOM manages every Spring/Testcontainers/driver version.
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    "developmentOnly"(platform(SpringBootPlugin.BOM_COORDINATES))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial"))
}

// Default test run: everything EXCEPT tests that demonstrate a known-broken
// implementation (those prove a bug on camera, so they are expected to fail) and
// wall-clock contracts (tag `timing`, run by timingTest below).
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("known-broken", "timing")
    }
}

// ./gradlew :engineering-patterns:contention:knownBroken
// Runs only the tests that are EXPECTED to fail (the "naive" implementations).
val testSourceSet = sourceSets["test"]
tasks.register<Test>("knownBroken") {
    description = "Runs tests tagged 'known-broken' - these are expected to fail."
    group = "verification"
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform {
        includeTags("known-broken")
    }
    outputs.upToDateWhen { false }
}

// CI's known-broken check, from the build cache: knownBrokenResults runs the same tagged tests as knownBroken but
// records their failures instead of failing (ignoreFailures), so Gradle can cache it like any test task; then
// verifyKnownBroken checks that every tagged class (and, in ML modules, every marked Python test) failed, with
// .github/scripts/check-known-broken.py, and writes a verdict file. Both are skipped (FROM-CACHE) when nothing they
// read changed. A demo that stopped failing fails verifyKnownBroken, which is then not cached.
//   ./gradlew verifyKnownBroken --continue
val knownBrokenResults = tasks.register<Test>("knownBrokenResults") {
    description = "Runs tests tagged 'known-broken' and records the results without failing (for verifyKnownBroken)."
    group = "verification"
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform {
        includeTags("known-broken")
    }
    ignoreFailures = true
    failOnNoDiscoveredTests = false     // most modules' demos are all tagged; a module may have none
    reports.junitXml.outputLocation = layout.buildDirectory.dir("test-results/knownBrokenResults")
    reports.html.outputLocation = layout.buildDirectory.dir("reports/tests/knownBrokenResults")
}
tasks.register<Exec>("verifyKnownBroken") {
    description = "Checks that every known-broken demo failed (from knownBrokenResults); cached when nothing changed."
    group = "verification"
    val script = rootProject.layout.projectDirectory.file(".github/scripts/check-known-broken.py")
    val javaResults = layout.buildDirectory.dir("test-results/knownBrokenResults")
    val pythonResults = layout.buildDirectory.file("test-results/pythonKnownBrokenResults/pytest.xml")
    val verdict = layout.buildDirectory.file("known-broken/verdict.txt")
    inputs.file(script).withPathSensitivity(PathSensitivity.NONE).withPropertyName("checker")
    inputs.files(knownBrokenResults).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("javaResults")
    // Where the tags and markers are: the checker reads them from the sources, not from the results.
    inputs.files(fileTree("src/test/java"), fileTree("python/tests") { exclude("**/__pycache__/**") })
        .withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("testSources")
    outputs.file(verdict)
    outputs.cacheIf { true }
    executable("python3")
    args(script.asFile.absolutePath, "--module", layout.projectDirectory.asFile.absolutePath,
        "--java-results", javaResults.get().asFile.absolutePath,
        "--python-results", pythonResults.get().asFile.absolutePath,
        "--out", verdict.get().asFile.absolutePath)
}

// ./gradlew :engineering-patterns:real-time-updates:timingTest
// Contracts that assert a wall-clock bound (tag `timing`, e.g. a p99 latency) need a machine that isn't busy
// with anything else: under CPU contention a stalled JVM, not the code, decides them. They are part of `check`,
// so `./gradlew build` runs them; CI leaves them out of its parallel build and runs them on their own afterwards
// (`timingTest --no-parallel`). Known-broken timing demos stay in knownBroken.
val timingTest = tasks.register<Test>("timingTest") {
    description = "Runs wall-clock contracts (tag 'timing'). Run them on an otherwise idle machine."
    group = "verification"
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform {
        includeTags("timing")
        excludeTags("known-broken")
    }
    failOnNoDiscoveredTests = false     // most modules have none
    shouldRunAfter(tasks.named("test"))
}
tasks.named("check") { dependsOn(timingTest) }

tasks.withType<Test>().configureEach {
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
