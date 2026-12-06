plugins {
    kotlin("jvm") version "2.4.0"
    id("io.bspec.kotlin")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation("io.bspec:bspec-annotations:0.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("io.micronaut:micronaut-http:4.7.0")
    implementation("io.micronaut:micronaut-http-client-core:4.7.0")
    implementation("io.micronaut:micronaut-retry:4.7.0")
    implementation("io.micronaut.security:micronaut-security-annotations:4.11.0")
    implementation("io.micronaut.data:micronaut-data-model:4.10.0")
    implementation("jakarta.transaction:jakarta.transaction-api:2.0.1")
    implementation("jakarta.validation:jakarta.validation-api:3.0.2")
}

bspec {
    bspecBinary.set("/home/pavel/Projects/bspec-rs/target/release/bspec-rs")
    verifyOnCompile.set(true)
}
