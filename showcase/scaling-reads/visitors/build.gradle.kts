plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// The visitors: NOT part of the product. They play a crowd that reads and reviews through the app's public API.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")

    testImplementation("org.awaitility:awaitility")
}
