// Convention plugin applied by every runnable module in this repo.
// Usage in a module:  plugins { id("ewsb.spring-boot-module") }
// The test tasks (knownBroken, verifyKnownBroken, timingTest, ...) come from ewsb.java-conventions.

import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    id("ewsb.java-conventions")
    id("org.springframework.boot")
}

dependencies {
    // Spring Boot's BOM manages every Spring/Testcontainers/driver version.
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    "developmentOnly"(platform(SpringBootPlugin.BOM_COORDINATES))
}
