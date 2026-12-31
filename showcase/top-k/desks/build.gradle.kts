plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// NOT part of Dueslip: the libraries that lend. It keeps its own books of what they lent, to compare with the board.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // RestClient's client, instead of the JDK's, which now and then stalls on bodies of 30 KB and more (spring-framework#37905).
    implementation("org.apache.httpcomponents.client5:httpclient5")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files and the contracts' vectors.
    for (dir in listOf("contracts", "postgres")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
    inputs.file("../compose.yaml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("compose")
}
