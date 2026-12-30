plugins {
    id("ewsb.spring-boot-module")
}

// The outside world: drivers' phones, the push provider and the maps API. Not part of the system.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")
}

tasks.bootBuildImage {
    imageName = "ewsb-uber/city"
}
