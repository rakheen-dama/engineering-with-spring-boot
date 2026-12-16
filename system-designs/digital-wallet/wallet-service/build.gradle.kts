plugins {
    id("ewsb.spring-boot-module")
}

// The ledger: accounts, transactions and their double-entry ledger entries, in Postgres (one database, or one per
// shard in episode 12). Every operation that touches two wallet accounts happens here, in one local transaction.
// Completed transactions leave through an outbox to Kafka (notifications).
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    // RestClient.Builder (Boot 4 auto-configures it in its own module), observed: outgoing calls carry the trace.
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")              // PSQLException's SQL states (40001, 40P01, 23505)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.bootBuildImage {
    imageName = "ewsb-digital-wallet/wallet-service"
}
