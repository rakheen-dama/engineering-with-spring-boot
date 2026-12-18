plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// Money in and out: linked cards and banks, top-ups, cash-outs, and the worker that finds out how they ended.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's database init script: the real users, with their real rights.
    inputs.dir("../postgres").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    inputs.dir("../contracts").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contracts")
}
