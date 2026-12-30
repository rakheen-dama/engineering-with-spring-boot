pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    // Lets Gradle download a JDK 25 toolchain automatically if one isn't installed.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "engineering-with-spring-boot"

// ── Core concepts ────────────────────────────────────────────────────
include(":core-concepts:api-design")
include(":core-concepts:data-modeling")
include(":core-concepts:consistent-hashing")

// ── ML system design ─────────────────────────────────────────────────
// Python (python/, a uv project: data, training, evaluation) + Spring Boot (serving). Plugin ewsb.python-ml.
include(":ml-system-design:feature-engineering")
include(":ml-system-design:harmful-content")

// ── Engineering patterns ─────────────────────────────────────────────
include(":engineering-patterns:contention")
include(":engineering-patterns:scaling-reads")
include(":engineering-patterns:blob-storage")
include(":engineering-patterns:multi-step-processes")
include(":engineering-patterns:scaling-writes")
include(":engineering-patterns:long-running-tasks")
include(":engineering-patterns:real-time-updates")

// ── Key technologies ─────────────────────────────────────────────────
include(":key-technologies:elasticsearch")
include(":key-technologies:kafka")
include(":key-technologies:redis")
include(":key-technologies:flink")
include(":key-technologies:postgres")
include(":key-technologies:temporal")
include(":key-technologies:timescaledb")
include(":key-technologies:change-data-capture")
include(":key-technologies:vector-databases")
include(":key-technologies:api-gateway")
include(":key-technologies:dynamodb")
include(":key-technologies:cassandra")

// ── System designs ───────────────────────────────────────────────────
// Several Spring Boot services per design (design-module skill), plus a system-tests project
// (ewsb.java-library) that starts them all in one JVM.
include(":system-designs:webhooks:gateway")
include(":system-designs:webhooks:orders-service")
include(":system-designs:webhooks:subscription-service")
include(":system-designs:webhooks:delivery-service")
include(":system-designs:webhooks:receiver")
include(":system-designs:webhooks:system-tests")
include(":system-designs:news-aggregator:gateway")
include(":system-designs:news-aggregator:publishers")
include(":system-designs:news-aggregator:ingestion-service")
include(":system-designs:news-aggregator:media-service")
include(":system-designs:news-aggregator:feed-service")
include(":system-designs:news-aggregator:system-tests")
include(":system-designs:payment-system:gateway")
include(":system-designs:payment-system:network")
include(":system-designs:payment-system:merchant")
include(":system-designs:payment-system:payment-service")
include(":system-designs:payment-system:card-vault")
include(":system-designs:payment-system:reconciliation-service")
include(":system-designs:payment-system:webhook-service")
include(":system-designs:payment-system:system-tests")
include(":system-designs:digital-wallet:gateway")
include(":system-designs:digital-wallet:payment-network")
include(":system-designs:digital-wallet:wallet-service")
include(":system-designs:digital-wallet:notification-service")
include(":system-designs:digital-wallet:funding-service")
include(":system-designs:digital-wallet:system-tests")
include(":system-designs:youtube:gateway")
include(":system-designs:youtube:video-service")
include(":system-designs:youtube:processing-service")
include(":system-designs:youtube:system-tests")
include(":system-designs:top-k:gateway")
include(":system-designs:top-k:view-ingest")
include(":system-designs:top-k:counter-service")
include(":system-designs:top-k:topk-service")
include(":system-designs:top-k:system-tests")
include(":system-designs:strava:gateway")
include(":system-designs:strava:activity-service")
include(":system-designs:strava:live-service")
include(":system-designs:strava:leaderboard-service")
include(":system-designs:strava:phone")
include(":system-designs:strava:system-tests")
include(":system-designs:news-feed:gateway")
include(":system-designs:news-feed:post-service")
include(":system-designs:news-feed:follow-service")
include(":system-designs:news-feed:feed-service")
include(":system-designs:news-feed:system-tests")
include(":system-designs:uber:gateway")
include(":system-designs:uber:ride-service")
include(":system-designs:uber:location-service")
include(":system-designs:uber:matching-service")
include(":system-designs:uber:city")
include(":system-designs:uber:system-tests")
include(":system-designs:job-scheduler:gateway")
include(":system-designs:job-scheduler:schedule-service")
include(":system-designs:job-scheduler:worker-service")
include(":system-designs:job-scheduler:outside")
include(":system-designs:job-scheduler:system-tests")
