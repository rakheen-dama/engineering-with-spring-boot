plugins {
    id("ewsb.spring-boot-module")
}

// The outside world: a merchant's shop. Serves the checkout page, calls the payment system's API with its keys,
// receives webhooks, and records everything it was sent (episode 3 asks whether a card number was among it).
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-payment-system/merchant"
}
