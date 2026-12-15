plugins {
    id("ewsb.java-library")
}

// The design's contracts: every service started as its own Spring context, on a random port, in this JVM
// (SystemUnderTest), with Postgres and Kafka in Testcontainers. Each episode's options are configuration
// properties on the service they change.
dependencies {
    testImplementation(project(":system-designs:webhooks:gateway"))
    testImplementation(project(":system-designs:webhooks:orders-service"))
    testImplementation(project(":system-designs:webhooks:subscription-service"))
    testImplementation(project(":system-designs:webhooks:delivery-service"))
    testImplementation(project(":system-designs:webhooks:receiver"))

    // The services' own dependencies are on the runtime classpath only (they are `implementation`); what the tests
    // compile against is declared here.
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework:spring-web")                       // RestClient
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("org.apache.httpcomponents.client5:httpclient5")         // episode 10's test network
    testImplementation("org.postgresql:postgresql")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run the compose project's init script to create a database and a user per service.
    inputs.file("../postgres/init.sql").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    // Five Spring contexts per system, one system per test class.
    maxHeapSize = "1536m"
}
