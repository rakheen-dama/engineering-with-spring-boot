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
    // Boot forwards with it instead of the JDK's client, which now and then stalls on bodies of 30 KB and more
    // (spring-framework#37905; the lesson's ProxyClient).
    implementation("org.apache.httpcomponents.client5:httpclient5")

    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files and the contracts' vectors.
    for (dir in listOf("contracts")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
}
