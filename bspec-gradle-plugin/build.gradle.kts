plugins {
    kotlin("jvm")
    `java-gradle-plugin`
    `maven-publish`
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin-api:2.4.0")
}

gradlePlugin {
    plugins {
        create("bspecKotlin") {
            id = "io.bspec.kotlin"
            implementationClass = "io.bspec.gradle.BspecGradlePlugin"
        }
    }
}
