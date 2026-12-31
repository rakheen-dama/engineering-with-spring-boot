plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// A Temporal workflow per search and per batch. No database: what it knows is in Temporal.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")        // for the actuator only
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation(libs.temporal.sdk)
    implementation(libs.temporal.opentracing)        // one trace per ride: Temporal's interceptor onto Boot's OpenTelemetry
    implementation("io.opentelemetry:opentelemetry-opentracing-shim")

    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
    testImplementation(libs.temporal.testing)
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files and the contracts' vectors.
    for (dir in listOf("contracts", "postgres", "temporal")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    inputs.file("../compose.yaml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("compose")
}
