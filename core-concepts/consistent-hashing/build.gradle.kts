plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // Plain Lettuce (Boot-managed), one client per cache node: the router in this module decides which node
    // a key lives on, so there is no Redis Cluster client and no Spring Data Redis.
    implementation("io.lettuce:lettuce-core")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
}

// The simulation sweep is tagged `simulation`: no Docker, a million-key ring in memory, numbers for the README.
// It is left out of `test` and run on its own.
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("known-broken", "simulation")
    }
}

tasks.register<Test>("simulate") {
    description = "Runs the placement sweep (tag 'simulation') and prints its tables."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("simulation")
    }
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}
