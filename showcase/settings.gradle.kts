// The showcase is a SEPARATE Gradle build: the root build, CI and Dependabot's Gradle
// updates never see it. Run it from the repo root with the root wrapper:
//   ./gradlew -p showcase build
//   ./gradlew -p showcase :webhooks:delivery-service:bootRun
pluginManagement {
    // Same convention plugins as the lesson modules (Java 25 toolchain, Boot BOM, compiler flags).
    includeBuild("../build-logic")
    // Showcase-only plugins: showcase.service (production defaults) and showcase.ui (the React UI in the jar).
    includeBuild("build-logic") { name = "showcase-build-logic" }   // the repo's is :build-logic already
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
    versionCatalogs {
        // Same versions as the lessons: a final version never drifts from what its lesson proved.
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "showcase"

// One block per app, added by the showcase-app skill. Paths follow catalog.yaml ids.

// webhooks (the pilot): outbound webhooks of a commerce platform, plus the demo merchant's server.
include(
    ":webhooks:gateway",
    ":webhooks:orders-service",
    ":webhooks:subscription-service",
    ":webhooks:delivery-service",
    ":webhooks:merchant-app",
    ":webhooks:e2e-tests",
)

// contention: Frontrow, a ticketing site, plus the demo crowd that plays a sale against it.
include(
    ":contention:app",
    ":contention:crowd",
)

// scaling-reads: Thistlewick, a garden shop's catalogue, plus the demo visitors that read it.
include(
    ":scaling-reads:app",
    ":scaling-reads:visitors",
)

// payment-system: Copperbell, a card processor, plus two stand-ins (the card network and a demo shop).
include(
    ":payment-system:gateway",
    ":payment-system:payment-service",
    ":payment-system:card-vault",
    ":payment-system:reconciliation-service",
    ":payment-system:webhook-service",
    ":payment-system:card-network",
    ":payment-system:demo-shop",
    ":payment-system:e2e-tests",
)

// digital-wallet: Pennywell, a wallet that keeps its own books, plus a stand-in for the network, the bank and a crowd.
include(
    ":digital-wallet:gateway",
    ":digital-wallet:wallet-service",
    ":digital-wallet:funding-service",
    ":digital-wallet:notification-service",
    ":digital-wallet:outside-world",
    ":digital-wallet:e2e-tests",
)

// youtube: Benchreel, short how-to clips from small workshops.
include(
    ":youtube:gateway",
    ":youtube:video-service",
    ":youtube:processing-service",
    ":youtube:e2e-tests",
)

// strava: Fellmark, a recorder for runs and rides where the signal is poor, plus the companions, the other athletes' phones.
include(
    ":strava:gateway",
    ":strava:activity-service",
    ":strava:live-service",
    ":strava:leaderboard-service",
    ":strava:companions",
    ":strava:e2e-tests",
)

// uber: Kerbline, ride hailing for one city, plus the city, the stand-in for other drivers, push and maps.
include(
    ":uber:gateway",
    ":uber:ride-service",
    ":uber:location-service",
    ":uber:matching-service",
    ":uber:city",
    ":uber:e2e-tests",
)

// top-k: Dueslip, the live loan board of a library network, plus the desks, the stand-in for the libraries that lend.
include(
    ":top-k:gateway",
    ":top-k:loan-ingest",
    ":top-k:loan-counter",
    ":top-k:top-titles",
    ":top-k:desks",
    ":top-k:e2e-tests",
)

// instagram: Halfstop, photos and short videos from the people somebody follows.
include(
    ":instagram:gateway",
    ":instagram:post-service",
    ":instagram:follow-service",
    ":instagram:feed-service",
    ":instagram:processing-service",
    ":instagram:e2e-tests",
)

// The dashboard: starts, stops and watches the apps above (127.0.0.1:31000, never deployed).
include(":dashboard:app")
