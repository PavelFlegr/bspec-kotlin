pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "bspec-kotlin"

include(
    "bspec-annotations",
    "bspec-compiler-plugin",
    "bspec-compiler-plugin-k1",
    "bspec-gradle-plugin",
)
