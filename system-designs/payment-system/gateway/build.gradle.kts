plugins {
    id("ewsb.spring-boot-module")
}

// The edge: authenticates every merchant request (episode 2: an API key, or a signed request with a nonce kept in
// Redis) and routes it to the service that owns it.
dependencies {
    // Spring Cloud 2026.0.x: the release train built against Boot 4.2.0 (as in key-technologies/api-gateway).
    implementation(platform(libs.spring.cloud.bom))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    // Plain Lettuce (Boot-managed), no Spring Data Redis: one command, SET NX PX, is the whole nonce store.
    implementation("io.lettuce:lettuce-core")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-payment-system/gateway"
}
