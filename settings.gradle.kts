pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    // Lets Gradle download a JDK 25 toolchain automatically if one isn't installed.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "engineering-with-spring-boot"

// ── Engineering patterns ─────────────────────────────────────────────
include(":engineering-patterns:contention")
include(":engineering-patterns:scaling-reads")

// Add new modules here as they get code, e.g.
// include(":engineering-patterns:scaling-reads")
// include(":key-technologies:redis")
