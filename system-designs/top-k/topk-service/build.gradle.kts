plugins {
    id("ewsb.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    // Plain Lettuce (Boot-managed), no Spring Data Redis.
    implementation("io.lettuce:lettuce-core")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")
}

tasks.bootBuildImage {
    imageName = "ewsb-top-k/topk-service"
}
