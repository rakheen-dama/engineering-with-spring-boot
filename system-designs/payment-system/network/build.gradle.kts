plugins {
    id("ewsb.spring-boot-module")
}

// The outside world: a card network and its issuers. Not part of the payment system; it keeps its state in memory,
// approves or declines by card number, answers status inquiries and reversals, and writes the daily settlement file.
// Faults (a lost response, a lost request, a held authorization) are switched on through its admin API.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-payment-system/network"
}
