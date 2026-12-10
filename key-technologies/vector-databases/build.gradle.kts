plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // JdbcClient and Flyway, no JPA: the SQL (and what EXPLAIN says about it) is the lesson.
    // Vectors travel as text ('[0.1,0.2,...]'::vector), so no pgvector JDBC type is needed.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    // all-MiniLM-L6-v2 run in-process with ONNX Runtime; the model ships inside the jar (no network, no API key).
    implementation(libs.langchain4j.embeddings.minilm)
    // Episode 8's second model, BAAI bge-small-en-v1.5: also 384 dimensions, so Postgres cannot tell their vectors apart.
    implementation(libs.langchain4j.embeddings.bge.small)

    // Episode 10: a purpose-built vector database, over gRPC.
    implementation(libs.qdrant.client)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-qdrant")
}
