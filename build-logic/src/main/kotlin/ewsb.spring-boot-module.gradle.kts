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
// implementation. Those prove a bug on camera, so they are expected to fail.
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("known-broken")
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

tasks.withType<Test>().configureEach {
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
