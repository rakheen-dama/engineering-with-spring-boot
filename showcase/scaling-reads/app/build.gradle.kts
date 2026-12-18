plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
    id("showcase.ui")       // the React UI (../ui) is built into this jar: one process, one URL
}

// Thistlewick: the catalogue, reviews and prices in Postgres, finished product pages in Redis. The entry point.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")   // the demo visitors' route, nothing else
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's database init script: the real user, with its real rights.
    inputs.dir("../postgres").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
}
