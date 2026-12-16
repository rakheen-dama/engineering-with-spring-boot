plugins {
    id("ewsb.spring-boot-module")
}

// Money in and out of the wallet through the payment network: top-ups (charge a card, credit the wallet once the
// charge is confirmed) and cash-outs (hold the money in the wallet, pay it out, settle or reverse). Receives the
// network's signed webhooks and reconciles what they never told it.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-digital-wallet/funding-service"
}
