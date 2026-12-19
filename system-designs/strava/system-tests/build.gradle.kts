plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service (and the phones) started as its own Spring context, on its own port, in this
// JVM (SystemUnderTest), with Postgres, Kafka, Redis and RustFS in Testcontainers. Each episode's options are
// configuration properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:strava:gateway"))
    testImplementation(project(":system-designs:strava:activity-service"))
    testImplementation(project(":system-designs:strava:live-service"))
    testImplementation(project(":system-designs:strava:leaderboard-service"))
    testImplementation(project(":system-designs:strava:phone"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")                       // RestClient
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("io.lettuce:lettuce-core")                               // INFO commandstats (episode 12)
    testImplementation("org.apache.kafka:kafka-clients")                        // duplicate events (episode 11b)
    testImplementation("org.postgresql:postgresql")
    testImplementation("com.zaxxer:HikariCP")                                   // row counts (RowsRead)
    testImplementation(platform(libs.aws.bom))
    testImplementation("software.amazon.awssdk:s3")                             // an object that is gone (episode 7b)
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run the compose project's init script (a user per service, its databases).
    inputs.file("../postgres/init.sql").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    // Five Spring contexts per system, one system per test class.
    maxHeapSize = "1536m"
}

// Measurement sweeps (tag `measurement`): not contracts, so `test` leaves them out; `measure` runs them and writes
// their tables to build/measurements/.
//   ./gradlew :system-designs:strava:system-tests:measure      (load-tests/strava/measure.sh runs it too)
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("measurement")
    }
}

tasks.register<Test>("measure") {
    group = "verification"
    description = "Runs the measurement sweeps (points lost, bytes per point, live traffic, leaderboard reads)."
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("measurement")
    }
    systemProperty("ewsb.measurements", layout.buildDirectory.dir("measurements").get().asFile.absolutePath)
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
