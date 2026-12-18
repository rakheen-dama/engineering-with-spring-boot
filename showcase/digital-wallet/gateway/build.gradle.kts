plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
    id("showcase.ui")       // the React UI (../ui) is built into this jar: one process, one URL
}

// The entry point: the UI, who is calling, and the routes.
dependencies {
    implementation(platform(libs.spring.cloud.bom))   // Spring Cloud 2026.0.x: built against Boot 4.2
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc")

    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    inputs.dir("../contracts").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contracts")
}
