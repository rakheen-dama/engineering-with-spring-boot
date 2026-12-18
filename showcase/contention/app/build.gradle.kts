plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
    id("showcase.ui")       // the React UI (../ui) is built into this jar: one process, one URL
}

// Frontrow: events, seat maps, holds, standing tickets and orders, in one Postgres database. The entry point.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")   // the demo crowd's route, nothing else
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}
