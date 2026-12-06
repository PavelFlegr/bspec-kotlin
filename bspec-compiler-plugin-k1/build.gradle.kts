import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    kotlin("jvm")
    `maven-publish`
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_0)
        apiVersion.set(KotlinVersion.KOTLIN_2_0)
    }
}

sourceSets {
    main {
        kotlin.srcDir(file("../bspec-compiler-plugin/src/main/kotlin"))
        kotlin.exclude("io/bspec/compiler/IrCompat.kt")
        kotlin.exclude("io/bspec/compiler/BspecCompilerPluginRegistrar.kt")
    }
}

dependencies {
    compileOnly("org.jetbrains.kotlin:kotlin-compiler-embeddable:1.9.25")
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}
