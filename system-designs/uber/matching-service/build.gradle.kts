plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    // Matching is a workflow on Temporal, wired by hand (as in system-designs/youtube and key-technologies/temporal).
    implementation(libs.temporal.sdk)
    // One trace per ride: Temporal's tracing interceptor (OpenTracing) onto Boot's OpenTelemetry, through OTel's shim.
    implementation(libs.temporal.opentracing)
    implementation("io.opentelemetry:opentelemetry-opentracing-shim")
    // Episode 5's TTL lock and episode 7's delay queue: plain Lettuce.
    implementation("io.lettuce:lettuce-core")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation(libs.temporal.testing)
}

tasks.bootBuildImage {
    imageName = "ewsb-uber/matching-service"
}
