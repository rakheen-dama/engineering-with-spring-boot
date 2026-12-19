plugins {
    id("ewsb.spring-boot-module")
}

// The phones: a stand-in for the mobile app, with real recording, journal and sync code (episodes 4, 5, 8b).
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
}

tasks.bootBuildImage {
    imageName = "ewsb-strava/phone"
}
