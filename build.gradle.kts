plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.flyway)
    alias(libs.plugins.spotless)
}

dependencies {
    // hotlibs
    implementation(platform(libs.hotlibs.platform))
    implementation(libs.hotlibs.database) {
        capabilities {
            requireCapability("no.nav.hjelpemidler:database-postgresql")
        }
    }
    implementation(libs.hotlibs.http)
    implementation(libs.hotlibs.logging)
    implementation(libs.hotlibs.rapidsAndRivers)
    implementation(libs.hotlibs.serialization)

    implementation(libs.dbScheduler)

    // Ktor
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.jackson3)
}

spotless {
    kotlin {
        ktlint().editorConfigOverride(
            mapOf(
                "ktlint_standard_comment-wrapping" to "disabled",
                "ktlint_standard_max-line-length" to "disabled",
                "ktlint_standard_value-argument-comment" to "disabled",
                "ktlint_standard_value-parameter-comment" to "disabled",
            ),
        )
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint()
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

application {
    mainClass = "no.nav.hjelpemidler.infotrygd.poller.ApplicationKt"
}

testing {
    suites {
        @Suppress("UnstableApiUsage")
        val test =
            named<JvmTestSuite>("test") {
                useJUnitJupiter(libs.versions.junit)
                dependencies {
                    implementation(libs.hotlibs.database) {
                        capabilities {
                            requireCapability("no.nav.hjelpemidler:database-testcontainers")
                        }
                    }
                    implementation(libs.hotlibs.test)
                    implementation(libs.hotlibs.test) {
                        capabilities {
                            requireCapability("no.nav.hjelpemidler:test-ktor")
                        }
                    }
                    implementation(libs.rapidsAndRivers.test)
                }
            }
    }
}

tasks.shadowJar {
    mergeServiceFiles()
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
}

buildscript {
    dependencies {
        classpath(libs.flyway.database.postgresql)
    }
}

flyway {
    url = "jdbc:postgresql://localhost:5432/infotrygd_poller?reWriteBatchedInserts=true"
    user = System.getenv("FLYWAY_USER")
    password = System.getenv("FLYWAY_PASSWORD")
    cleanDisabled = false
}
