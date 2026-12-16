plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service started as its own Spring context, on its own port, in this JVM
// (SystemUnderTest), with Postgres, Kafka, Redis (a primary and two replicas), RustFS and the edge cache in
// Testcontainers. Each episode's options are configuration properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:news-aggregator:gateway"))
    testImplementation(project(":system-designs:news-aggregator:publishers"))
    testImplementation(project(":system-designs:news-aggregator:ingestion-service"))
    testImplementation(project(":system-designs:news-aggregator:media-service"))
    testImplementation(project(":system-designs:news-aggregator:feed-service"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")                       // RestClient
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("io.lettuce:lettuce-core")                               // INFO commandstats per node
    testImplementation("org.apache.kafka:kafka-clients")                        // consumer lag, offset resets
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run the compose project's init script (a database and a user per service) and its edge config.
    inputs.file("../postgres/init.sql").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    inputs.dir("../edge").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("edgeConfig")
    // Five Spring contexts per system (six in episode 8), one system per test class.
    maxHeapSize = "1536m"
}
