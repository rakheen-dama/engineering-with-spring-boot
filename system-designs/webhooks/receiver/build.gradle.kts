plugins {
    id("ewsb.spring-boot-module")
}

// The customer's application, a stand-in outside the provider's system: it receives webhooks, verifies them and
// applies them to its own database. Its admin API sets per-hook behaviour (fail, hold, refuse the challenge).
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")
}

tasks.bootBuildImage {
    imageName = "ewsb-webhooks/receiver"
}
