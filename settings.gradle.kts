rootProject.name = "Nuvio"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        // CI occasionally cannot resolve the published Compose plugin from Maven Central.
        // Keep JetBrains' cache as a fallback for its own packages only.
        if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
            maven("https://cache-redirector.jetbrains.com/maven-central") {
                name = "JetBrainsComposeCache"
                content { includeGroupAndSubgroups("org.jetbrains.compose") }
            }
        }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

include(":composeApp")
include(":androidApp")
include(":baselineprofile")
