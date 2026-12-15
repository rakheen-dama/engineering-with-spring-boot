// A plain Java 25 library: no Spring Boot plugin, no boot jar. Used by system-designs/<design>/contracts and
// system-designs/<design>/system-tests, which start the design's services in one JVM.
// Usage:  plugins { id("ewsb.java-library") }
// Same compiler flags and test tasks as the runnable modules (ewsb.java-conventions); Spring Boot's BOM manages
// versions, so a system test uses the same Spring, Testcontainers and driver versions as the services it starts.

import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    `java-library`
    id("ewsb.java-conventions")
}

dependencies {
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
}
