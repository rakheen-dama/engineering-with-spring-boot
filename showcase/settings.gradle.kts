// The showcase is a SEPARATE Gradle build: the root build, CI and Dependabot's Gradle
// updates never see it. Run it from the repo root with the root wrapper:
//   ./gradlew -p showcase build
//   ./gradlew -p showcase :webhooks:delivery-service:bootRun
pluginManagement {
    // Same convention plugins as the lesson modules (Java 25 toolchain, Boot BOM, compiler flags).
    includeBuild("../build-logic")
    // Showcase-only plugins (e.g. building the React UI into the jar) go in showcase/build-logic
    // once the pilot creates it: add includeBuild("build-logic") here then.
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
    versionCatalogs {
        // Same versions as the lessons: a final version never drifts from what its lesson proved.
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "showcase"

// One block per app, added by the showcase-app skill. Paths follow catalog.yaml ids, e.g.
// include(":webhooks:gateway", ":webhooks:delivery-service", ...)
