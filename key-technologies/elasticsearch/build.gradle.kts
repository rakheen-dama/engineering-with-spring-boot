plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // The plain elasticsearch-java client (ElasticsearchClient), not Spring Data repositories:
    // refresh policy, if_seq_no, search_after, PIT and version_type are the lesson, so they stay visible.
    implementation("org.springframework.boot:spring-boot-starter-elasticsearch")
    // Episode 9 only: Postgres is the source of truth, Elasticsearch the search copy.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-elasticsearch")
    testImplementation("org.testcontainers:testcontainers-postgresql")
}
