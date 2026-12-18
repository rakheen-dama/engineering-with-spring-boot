plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
    id("showcase.ui")       // the React UI (../ui) is built into this jar: one process, one URL
}

// The entry point: the UI, the signed merchant API (/v1), and the dashboard's API (/api) behind a sign-in. Signatures'
// nonces and dashboard sessions are in Redis, so any number of gateways share them.
dependencies {
    implementation(platform(libs.spring.cloud.bom))   // Spring Cloud 2026.0.x: built against Boot 4.2
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-session-data-redis")
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc")

    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    inputs.dir("../contracts/vectors")   // read from the folder, not the classpath
}
