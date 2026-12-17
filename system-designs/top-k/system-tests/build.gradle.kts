plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service started as its own Spring context, on its own port, in this JVM
// (SystemUnderTest), with TimescaleDB, Kafka and Redis in Testcontainers. Each episode's options are configuration
// properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:top-k:gateway"))
    testImplementation(project(":system-designs:top-k:view-ingest"))
    testImplementation(project(":system-designs:top-k:counter-service"))
    testImplementation(project(":system-designs:top-k:topk-service"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")                       // RestClient
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("io.lettuce:lettuce-core")                               // episode 10: MEMORY USAGE
    testImplementation("org.apache.kafka:kafka-clients")                        // end offsets, partitioner hash
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run the compose project's init script (the counter user, TimescaleDB in template1).
    inputs.file("../postgres/init.sql").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    // Four Spring contexts per system, one system per test class.
    maxHeapSize = "1536m"
}
