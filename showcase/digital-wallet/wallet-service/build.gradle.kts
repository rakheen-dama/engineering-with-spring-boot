plugins {
    id("ewsb.spring-boot-module")
    id("showcase.service")
}

// The ledger: people, accounts, balances, movements and their entries. Every movement of money is one transaction here.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")              // PSQLException names the constraint that refused

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.awaitility:awaitility")
}

tasks.withType<Test>().configureEach {
    // The tests run compose's database init script: the real users, with their real rights.
    inputs.dir("../postgres").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("postgresInit")
    inputs.dir("../contracts").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contracts")
}

// How many payments a second one account takes, its balance in one row and in eight (contracts/README.md, "Risk checks").
// Not part of the build: ./gradlew -p showcase :digital-wallet:wallet-service:measureBusyAccount [-Pcpus=1] [--args=http]
tasks.register<JavaExec>("measureBusyAccount") {
    description = "Payments per second into one account, 1 to 64 customers at once. Takes about 4 minutes, needs Docker."
    group = "verification"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.MeasureBusyAccount"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    providers.gradleProperty("cpus").orNull?.let { jvmArgs("-XX:ActiveProcessorCount=$it") }
}
