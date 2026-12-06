plugins {
    kotlin("jvm") version "2.4.0"
    id("io.bspec.kotlin")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation("io.bspec:bspec-annotations:0.1.0")
    implementation("jakarta.persistence:jakarta.persistence-api:3.1.0")
    implementation("jakarta.transaction:jakarta.transaction-api:2.0.1")
    implementation("jakarta.ws.rs:jakarta.ws.rs-api:3.1.0")
    implementation("jakarta.annotation:jakarta.annotation-api:2.1.1")
    implementation("jakarta.validation:jakarta.validation-api:3.0.2")
}

bspec {
    bspecBinary.set("/home/pavel/Projects/bspec-rs/target/release/bspec-rs")
    verifyOnCompile.set(true)
}
