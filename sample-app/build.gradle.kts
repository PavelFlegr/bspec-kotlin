plugins {
    kotlin("jvm") version "2.4.0"
    id("io.bspec.kotlin")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation("io.bspec:bspec-annotations:0.1.0")
}

bspec {
    bspecBinary.set("/home/pavel/Projects/bspec-rs/target/release/bspec-rs")
    verifyOnCompile.set(true)
}
