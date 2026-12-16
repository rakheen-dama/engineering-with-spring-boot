plugins {
    id("ewsb.spring-boot-module")
}

// The outside world: a card processor and bank rails (Stripe or ACH in the source). Not part of the wallet; it keeps
// its state in memory, charges cards and sends payouts with idempotency keys, and reports outcomes by signed webhooks
// it retries. Faults (a declined charge after acceptance, a lost reply, a duplicated or dropped webhook, a failed
// payout) are switched on through its admin API.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-digital-wallet/payment-network"
}
