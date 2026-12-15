plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    // Spring Cloud 2026.0.x: the release train built against Boot 4.2.0.
    implementation(platform(libs.spring.cloud.bom))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // The gateway itself: routes are RouterFunctions, filters are HandlerFilterFunctions (servlet stack,
    // virtual threads), so every strategy is a small Java class.
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc")
    // Episode 7: gateway-to-service load balancing (lb() filter, health-checked instance lists).
    implementation("org.springframework.cloud:spring-cloud-starter-loadbalancer")
    // Episode 3: JWT checks with Nimbus, called by the gateway's own filter (no Spring Security filter chain).
    implementation("org.springframework.security:spring-security-oauth2-jose")
    // Episode 5: Bucket4j token buckets, in memory or in Redis (plain Lettuce, Boot-managed).
    implementation(libs.bucket4j.core)
    implementation(libs.bucket4j.lettuce)
    implementation("io.lettuce:lettuce-core")
    // Episode 8: the gateway's LocalResponseCache is a Caffeine cache.
    implementation("com.github.ben-manes.caffeine:caffeine")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.awaitility:awaitility")
}

// Tests read nginx/ from the module folder (copied into containers), not from the classpath. Declared as test
// inputs, so a change there reruns the tests instead of reusing cached results (.github/scripts/check-test-inputs.py).
tasks.withType<Test>().configureEach {
    inputs.dir("nginx").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("testFiles.nginx")
}
