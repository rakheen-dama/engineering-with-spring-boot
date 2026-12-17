// Showcase-only convention plugins (the lesson modules never see them). Included by showcase/settings.gradle.kts.
dependencyResolutionManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    versionCatalogs {
        // The repo's one catalog: the showcase builds on the same Spring Boot the lessons proved.
        create("libs") {
            from(files("../../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "showcase-build-logic"
