plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// The crowd: NOT part of the product. It plays hundreds of simultaneous buyers against the app's public API.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")

    testImplementation("org.awaitility:awaitility")
}
