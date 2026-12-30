plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service (and the city around them) started as its own Spring context, on its own port,
// in this JVM (SystemUnderTest), with Postgres, Kafka, three Redis servers and Temporal in Testcontainers. Each
// episode's options are configuration properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:uber:gateway"))
    testImplementation(project(":system-designs:uber:ride-service"))
    testImplementation(project(":system-designs:uber:location-service"))
    testImplementation(project(":system-designs:uber:matching-service"))
    testImplementation(project(":system-designs:uber:city"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")                       // RestClient
    testImplementation("org.springframework.kafka:spring-kafka")               // stop a listener (episode 8)
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("io.lettuce:lettuce-core")                               // INFO commandstats (episode 10)
    testImplementation(libs.temporal.sdk)                                       // what became of a batch (episode 11)
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run the compose project's init script (a user per service, its databases).
    inputs.file("../postgres/init.sql").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    // Five or six Spring contexts per system, one system per test class.
    maxHeapSize = "1536m"
}

// Measurement sweeps (tag `measurement`): not contracts, so `test` leaves them out; `measure` runs them and writes
// their tables to build/measurements/.
//   ./gradlew :system-designs:uber:system-tests:measure      (load-tests/uber/measure.sh runs it too)
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("measurement")
    }
}

tasks.register<Test>("measure") {
    group = "verification"
    description = "Runs the measurement sweeps (cost of a ping, pings against error, shards per search, silent drivers)."
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("measurement")
    }
    systemProperty("ewsb.measurements", layout.buildDirectory.dir("measurements").get().asFile.absolutePath)
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
