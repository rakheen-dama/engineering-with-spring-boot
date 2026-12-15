// Convention plugin for ML system design modules: a Python half (uv project in python/) that generates data,
// trains and exports artifacts, next to the Spring Boot half that serves them.
// Usage in a module, after the Spring Boot convention:
//   plugins { id("ewsb.spring-boot-module"); id("ewsb.python-ml") }
//
// Layout it expects:
//   python/pyproject.toml, python/uv.lock     the uv project (Python package ewsb_ml_<module_with_underscores>)
//   python/src/<package>/train.py             `python -m <package>.train --out <dir>` writes the artifacts
//   features.yaml                             feature definitions both languages read (an input of train)
// and what train writes:
//   build/ml/main/   served artifacts  -> the classpath under ml/ (model, fitted parameters, the spec)
//   build/ml/test/   golden files      -> the test classpath under ml/
//
// Tasks: pythonSync, train, pythonTest (part of `check`), pythonKnownBroken (runs after `knownBroken`).

plugins {
    java
}

val pythonDir = layout.projectDirectory.dir("python")
val packageName = "ewsb_ml_" + project.name.replace('-', '_')
// Running Python writes __pycache__/*.pyc next to the sources; left in, they would change the cache key per machine.
val pythonSources = fileTree(pythonDir.dir("src")) { exclude("**/__pycache__/**") }
val pythonTests = fileTree(pythonDir.dir("tests")) { exclude("**/__pycache__/**") }
val uvProject = listOf(pythonDir.file("pyproject.toml"), pythonDir.file("uv.lock"), pythonDir.file(".python-version"))
val featureSpec = layout.projectDirectory.file("features.yaml")
val mlDir = layout.buildDirectory.dir("ml")

// Every Python task needs uv. Its absolute path is resolved from the build's PATH: a bare "uv" would be looked up
// in the PATH the Gradle daemon started with, which may be older than the shell's (an IDE-started daemon).
val uvPath: Provider<String> = providers.environmentVariable("PATH").orElse("").map { path ->
    path.split(File.pathSeparator).map { File(it, "uv") }.firstOrNull { it.canExecute() }?.absolutePath ?: ""
}
val checkUv = tasks.register("checkUv") {
    description = "Fails with install instructions when uv is not on the PATH."
    group = "python"
    val uv = uvPath
    doLast {
        if (uv.get().isEmpty()) {
            throw GradleException(
                "uv is not installed or not on the PATH. ML modules run their Python half with it.\n" +
                    "Install: https://docs.astral.sh/uv/getting-started/installation/ (macOS: brew install uv)")
        }
    }
}
val uv = uvPath.map { it.ifEmpty { "uv" } }

// Fast when nothing changed, so it runs every time (a .venv holds absolute paths: not worth caching).
val pythonSync = tasks.register<Exec>("pythonSync") {
    description = "Creates or updates python/.venv from uv.lock (uv sync --frozen)."
    group = "python"
    dependsOn(checkUv)
    workingDir(pythonDir)
    executable(uv.get())
    args("sync", "--frozen")
}

// Paths are relative to python/, so the cache key is the same on every machine.
val train = tasks.register<Exec>("train") {
    description = "Generates the synthetic data, trains, and exports artifacts to build/ml."
    group = "python"
    dependsOn(pythonSync)
    workingDir(pythonDir)
    executable(uv.get())
    args("run", "--frozen", "--no-sync", "python", "-m", "$packageName.train", "--out", "../build/ml")
    inputs.files(pythonSources).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(uvProject).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(featureSpec).withPathSensitivity(PathSensitivity.RELATIVE)
    val out = mlDir
    outputs.dir(out)
    outputs.cacheIf { true }
    doFirst { out.get().asFile.deleteRecursively() }   // no stale artifact from an earlier run survives
}

val pythonTest = tasks.register<Exec>("pythonTest") {
    description = "Runs the Python tests, except those marked known_broken."
    group = "verification"
    dependsOn(pythonSync)
    workingDir(pythonDir)
    executable(uv.get())
    args("run", "--frozen", "--no-sync", "pytest", "-p", "no:cacheprovider",
        "-m", "not known_broken", "--junitxml=../build/test-results/pythonTest/pytest.xml")
    inputs.files(pythonSources).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(pythonTests).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(uvProject).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(featureSpec).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(layout.buildDirectory.file("test-results/pythonTest/pytest.xml"))
    outputs.cacheIf { true }
}

// Expected to fail, like the Java knownBroken task: each test shows a pitfall. Its JUnit XML is what
// .github/scripts/check-known-broken.py reads, test by test.
val pythonKnownBroken = tasks.register<Exec>("pythonKnownBroken") {
    description = "Runs the Python tests marked known_broken - these are expected to fail."
    group = "verification"
    dependsOn(pythonSync)
    workingDir(pythonDir)
    executable(uv.get())
    args("run", "--frozen", "--no-sync", "pytest", "-p", "no:cacheprovider",
        "-m", "known_broken", "--junitxml=../build/test-results/pythonKnownBroken/pytest.xml")
    outputs.upToDateWhen { false }
    // If pytest dies before writing its report, an older one must not be read as this run's verdict.
    val report = layout.buildDirectory.file("test-results/pythonKnownBroken/pytest.xml")
    doFirst { report.get().asFile.delete() }
}

// The cacheable twin of pythonKnownBroken, for verifyKnownBroken: records the results (the exit code is ignored, the
// demos are meant to fail), and comes from the build cache when nothing it reads changed.
val pythonKnownBrokenResults = tasks.register<Exec>("pythonKnownBrokenResults") {
    description = "Runs the Python known_broken tests and records the results without failing (for verifyKnownBroken)."
    group = "verification"
    dependsOn(pythonSync)
    workingDir(pythonDir)
    executable(uv.get())
    args("run", "--frozen", "--no-sync", "pytest", "-p", "no:cacheprovider",
        "-m", "known_broken", "--junitxml=../build/test-results/pythonKnownBrokenResults/pytest.xml")
    isIgnoreExitValue = true
    inputs.files(pythonSources).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(pythonTests).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(uvProject).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(featureSpec).withPathSensitivity(PathSensitivity.RELATIVE)
    val report = layout.buildDirectory.file("test-results/pythonKnownBrokenResults/pytest.xml")
    outputs.file(report)
    outputs.cacheIf { true }
    doFirst { report.get().asFile.delete() }
}
tasks.named("verifyKnownBroken") {
    inputs.files(pythonKnownBrokenResults).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("pythonResults")
}

tasks.named("check") { dependsOn(pythonTest) }
// finalizedBy: the Python half runs even when the Java half fails (it is supposed to).
tasks.named("knownBroken") { finalizedBy(pythonKnownBroken) }

// Java always serves and tests the artifacts Python just built.
tasks.named<ProcessResources>("processResources") {
    from(mlDir.map { it.dir("main") }) { into("ml") }
    dependsOn(train)
}
tasks.named<ProcessResources>("processTestResources") {
    from(mlDir.map { it.dir("test") }) { into("ml") }
    dependsOn(train)
}
