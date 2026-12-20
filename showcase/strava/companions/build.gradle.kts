plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// NOT part of Fellmark: the other athletes' phones. No database: a journal file per activity, on a volume.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")

    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's own files and the contracts' vectors.
    for (dir in listOf("contracts")) {
        inputs.dir("../$dir").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName(dir)
    }
}
