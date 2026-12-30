plugins {
    id("ewsb.spring-boot-module")
}

// The edge: routes the public API to the service that owns it. Nothing else is routed (every service's /internal/**
// and actuator stay off the edge).
dependencies {
    // Spring Cloud 2026.0.x: the release train built against Boot 4.2.0 (as in key-technologies/api-gateway).
    implementation(platform(libs.spring.cloud.bom))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc")
    implementation("org.apache.httpcomponents.client5:httpclient5")   // ProxyClient (version: Spring Boot)
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-job-scheduler/gateway"
}
