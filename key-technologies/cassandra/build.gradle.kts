plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // The plain Apache Cassandra Java driver (a CqlSession bean, no Spring Data): consistency levels, the
    // coordinator, tracing and the token map are set and read per statement, and they are the lesson.
    implementation("org.springframework.boot:spring-boot-starter-cassandra")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.awaitility:awaitility")
}
